package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.core.status.Held;
import me.antir.abilityframework.builtin.ability7.core.status.combat.CombatStatuses;
import me.antir.abilityframework.builtin.ability7.core.status.combat.Guard;
import me.antir.abilityframework.builtin.ability7.core.status.combat.Parry;
import me.antir.abilityframework.builtin.ability7.core.status.combat.Perilous;
import me.antir.abilityframework.builtin.ability7.core.status.combat.Reactions;
import me.antir.abilityframework.builtin.ability7.core.status.combat.Stunned;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Scopes;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * The combat statuses as ops (D3). Every number is a formula read when the op runs, so a guard can grow
 * with level, charge or an attribute. Guard, Parry and Perilous go on Self; Stun goes on the targets.
 * To drop one early: {@code { "ClearStatus": "Guard" }}.
 */
public final class DefenceOps
{
    private DefenceOps() {}

    /** A defence hook: {@code Hit.*} readable, compiled like any other hook. */
    private static Hook reaction(Linker l, @Nullable BsonValue raw, String name)
    {
        if (raw == null) return Hook.EMPTY;
        l.push(name);
        try
        {
            return l.withScope(Scopes.HIT, () -> l.hook(raw));
        }
        finally
        {
            l.pop();
        }
    }

    /**
     * Gives a held status its way out: a deadline when {@code seconds} is positive, and the running cast
     * when {@code hold} is on and there is one. Neither: it stays until cleared.
     */
    private static void lifetime(EffectContext ctx, Held status, @Nullable Expr seconds, boolean hold)
    {
        if (seconds != null)
        {
            float s = seconds.eval(ctx);
            if (s > 0f) status.until(ctx.now + Math.max(1L, ctx.ticks(s)));
        }
        if (hold && ctx.castLane != null && ctx.owned == null) status.bind(ctx.lane, ctx.castId);
    }

    // ======================== Guard ========================
    /**
     * {@code { "Guard": 0.5 }} or {@code { "Guard": { "Amount", "Mode", "Angle", "StaminaPerHit", "Stat",
     * "Seconds", "Hold", "OnBlock", "OnBreak", "OnPierced" } }}. {@code Mode}: Multiply (default),
     * Subtract, Set or Cap. {@code Hold} (default true): lasts while the cast that raised it runs.
     */
    public static final class GuardSpec implements OpSpec
    {
        public static final BuilderCodec<GuardSpec> CODEC = BuilderCodec.builder(GuardSpec.class, GuardSpec::new)
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .append(new KeyedCodec<>("Mode", Codec.STRING), (s, v) -> s.mode = v, s -> s.mode).add()
            .append(new KeyedCodec<>("Angle", Formula.CODEC), (s, v) -> s.angle = v, s -> s.angle).add()
            .append(new KeyedCodec<>("StaminaPerHit", Formula.CODEC), (s, v) -> s.perHit = v, s -> s.perHit).add()
            .append(new KeyedCodec<>("Stat", Codec.STRING), (s, v) -> s.stat = v, s -> s.stat).add()
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Hold", Codec.BOOLEAN), (s, v) -> s.hold = v, s -> s.hold).add()
            .append(new KeyedCodec<>("OnBlock", RawBsonArrayCodec.INSTANCE), (s, v) -> s.onBlock = v, s -> s.onBlock).add()
            .append(new KeyedCodec<>("OnBreak", RawBsonArrayCodec.INSTANCE), (s, v) -> s.onBreak = v, s -> s.onBreak).add()
            .append(new KeyedCodec<>("OnPierced", RawBsonArrayCodec.INSTANCE), (s, v) -> s.onPierced = v, s -> s.onPierced).add()
            .build();

        Formula amount, angle, perHit, seconds;
        String mode, stat;
        Boolean hold;
        BsonValue onBlock, onBreak, onPierced;

        @Override
        public Op link(Linker l)
        {
            Guard.Mode m = Guard.Mode.of(mode);
            if (m == null)
            {
                l.error("Mode is Multiply, Subtract, Set or Cap");
                m = Guard.Mode.Multiply;
            }
            Guard.Mode fm = m;
            Expr amt = l.expr(amount, Expr.of(0.5f));
            Expr arc = l.expr(angle, Expr.of(100f));
            Expr cost = l.optionalExpr(perHit);
            int statIndex = cost != null ? l.statIndex(stat != null ? stat : "Stamina") : -1;
            if (cost == null && stat != null) l.error("Stat names what StaminaPerHit spends; there is no StaminaPerHit");
            Expr secs = l.optionalExpr(seconds);
            boolean held = hold == null || hold;
            Hook block = reaction(l, onBlock, "OnBlock");
            Hook broke = reaction(l, onBreak, "OnBreak");
            Hook pierced = reaction(l, onPierced, "OnPierced");
            return ctx ->
            {
                Reactions r = new Reactions(ctx.abilityIndex, block, broke, Hook.EMPTY, pierced);
                Guard g = Guard.raised(fm, amt.eval(ctx), arc.eval(ctx), cost != null ? cost.eval(ctx) : 0f, statIndex, r);
                lifetime(ctx, g, secs, held);
                ctx.sinks().putStatus(ctx.self, CombatStatuses.GUARD, g);
                return true;
            };
        }
    }

    // ======================== Parry ========================
    /**
     * {@code { "Parry": 0.2 }} or {@code { "Parry": { "Seconds", "Angle", "Grace", "InterruptSelf",
     * "InterruptAttacker", "Hold", "OnParry", "OnPierced" } }}. {@code Hold} is off by default: a window
     * from a tap must outlive the tap.
     */
    public static final class ParrySpec implements OpSpec
    {
        public static final BuilderCodec<ParrySpec> CODEC = BuilderCodec.builder(ParrySpec.class, ParrySpec::new)
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Angle", Formula.CODEC), (s, v) -> s.angle = v, s -> s.angle).add()
            .append(new KeyedCodec<>("Grace", Formula.CODEC), (s, v) -> s.grace = v, s -> s.grace).add()
            .append(new KeyedCodec<>("InterruptSelf", Codec.BOOLEAN), (s, v) -> s.interruptSelf = v, s -> s.interruptSelf).add()
            .append(new KeyedCodec<>("InterruptAttacker", Codec.BOOLEAN), (s, v) -> s.interruptAttacker = v, s -> s.interruptAttacker).add()
            .append(new KeyedCodec<>("Hold", Codec.BOOLEAN), (s, v) -> s.hold = v, s -> s.hold).add()
            .append(new KeyedCodec<>("OnParry", RawBsonArrayCodec.INSTANCE), (s, v) -> s.onParry = v, s -> s.onParry).add()
            .append(new KeyedCodec<>("OnPierced", RawBsonArrayCodec.INSTANCE), (s, v) -> s.onPierced = v, s -> s.onPierced).add()
            .build();

        Formula seconds, angle, grace;
        Boolean interruptSelf, interruptAttacker, hold;
        BsonValue onParry, onPierced;

        @Override
        public Op link(Linker l)
        {
            Expr secs = l.expr(seconds, Expr.of(0.2f));
            Expr arc = l.expr(angle, Expr.of(70f));
            Expr graceSecs = l.expr(grace, Expr.ZERO);
            boolean self = interruptSelf != null && interruptSelf;
            boolean attacker = interruptAttacker == null || interruptAttacker;
            boolean held = hold != null && hold;
            Hook parried = reaction(l, onParry, "OnParry");
            Hook pierced = reaction(l, onPierced, "OnPierced");
            return ctx ->
            {
                long window = Math.max(1L, ctx.ticks(secs.eval(ctx)));
                Reactions r = new Reactions(ctx.abilityIndex, Hook.EMPTY, Hook.EMPTY, parried, pierced);
                Parry p = Parry.opened(ctx.now, window, arc.eval(ctx), ctx.ticks(graceSecs.eval(ctx)), self, attacker, r);
                lifetime(ctx, p, null, held);
                ctx.sinks().putStatus(ctx.self, CombatStatuses.PARRY, p);
                return true;
            };
        }
    }

    // ======================== Stun ========================
    /**
     * {@code { "Stun": 1.25 }} or {@code { "Stun": { "Seconds", "Root", "Disarm", "Silence", "Interrupt" } }},
     * on every target. Each knob defaults on.
     */
    public static final class StunSpec implements OpSpec
    {
        public static final BuilderCodec<StunSpec> CODEC = BuilderCodec.builder(StunSpec.class, StunSpec::new)
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Root", Codec.BOOLEAN), (s, v) -> s.root = v, s -> s.root).add()
            .append(new KeyedCodec<>("Disarm", Codec.BOOLEAN), (s, v) -> s.disarm = v, s -> s.disarm).add()
            .append(new KeyedCodec<>("Silence", Codec.BOOLEAN), (s, v) -> s.silence = v, s -> s.silence).add()
            .append(new KeyedCodec<>("Interrupt", Codec.BOOLEAN), (s, v) -> s.interrupt = v, s -> s.interrupt).add()
            .build();

        Formula seconds;
        Boolean root, disarm, silence, interrupt;

        @Override
        public Op link(Linker l)
        {
            Expr secs = l.expr(seconds, Expr.ONE);
            boolean r = root == null || root, d = disarm == null || disarm, s = silence == null || silence, i = interrupt == null || interrupt;
            if (!r && !d && !s && !i) l.error("a Stun with every knob off does nothing");
            return (TargetOps.PerTarget) (ctx, t) ->
            {
                float v = secs.eval(ctx);
                if (v <= 0f) return;
                ctx.sinks().putStatus(t, CombatStatuses.STUNNED, Stunned.of(ctx.now + Math.max(1L, ctx.ticks(v)), r, d, s, i));
                ctx.sinks().witness(t, ctx.caster, ctx.abilityIndex);
            };
        }
    }

    // ======================== Perilous ========================
    /**
     * {@code { "Perilous": {} }} or {@code { "Perilous": { "Seconds", "Parryable", "Guardable", "Pierce",
     * "Breaks", "Hold" } }}, on Self. The bare form answers to nothing. {@code Hold} (default true): worn
     * while the swing's cast runs.
     */
    public static final class PerilousSpec implements OpSpec
    {
        public static final BuilderCodec<PerilousSpec> CODEC = BuilderCodec.builder(PerilousSpec.class, PerilousSpec::new)
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Parryable", Codec.BOOLEAN), (s, v) -> s.parryable = v, s -> s.parryable).add()
            .append(new KeyedCodec<>("Guardable", Codec.BOOLEAN), (s, v) -> s.guardable = v, s -> s.guardable).add()
            .append(new KeyedCodec<>("Pierce", Formula.CODEC), (s, v) -> s.pierce = v, s -> s.pierce).add()
            .append(new KeyedCodec<>("Breaks", Codec.BOOLEAN), (s, v) -> s.breaks = v, s -> s.breaks).add()
            .append(new KeyedCodec<>("Hold", Codec.BOOLEAN), (s, v) -> s.hold = v, s -> s.hold).add()
            .build();

        Formula seconds, pierce;
        Boolean parryable, guardable, breaks, hold;

        @Override
        public Op link(Linker l)
        {
            Expr secs = l.optionalExpr(seconds);
            Expr share = l.expr(pierce, Expr.ZERO);
            boolean p = parryable != null && parryable, g = guardable != null && guardable, b = breaks != null && breaks;
            boolean held = hold == null || hold;
            if (!g && (pierce != null || b)) l.error("Pierce and Breaks only matter on a Guardable blow");
            if (secs == null && !held) l.error("Perilous with Hold off needs Seconds, or it is never taken off");
            return ctx ->
            {
                Perilous w = Perilous.worn(p, g, share.eval(ctx), b);
                lifetime(ctx, w, secs, held);
                ctx.sinks().putStatus(ctx.self, CombatStatuses.PERILOUS, w);
                return true;
            };
        }
    }
}
