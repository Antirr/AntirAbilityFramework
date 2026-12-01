package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.EmptyExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.VelocityThresholdStyle;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.entity.InteractionChain;
import com.hypixel.hytale.server.core.entity.InteractionManager;
import com.hypixel.hytale.server.core.modules.interaction.InteractionModule;
import com.hypixel.hytale.server.core.modules.splitvelocity.VelocityConfig;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import me.antir.abilityframework.data.combat.DamageComposition;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.core.status.Held;
import me.antir.abilityframework.builtin.ability7.core.status.Status;
import me.antir.abilityframework.builtin.ability7.core.status.StatusType;
import me.antir.abilityframework.builtin.ability7.core.status.Statuses;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.builtin.ability7.runtime.Sinks;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ops that act on every selected target. All world writes go to the sinks; formulas are evaluated per
 * target, so {@code Target.*} and {@code Distance} read the one being hit.
 */
public final class TargetOps
{
    private TargetOps() {}

    /** Runs {@code body} once per target with {@code ctx.target} set. Public, so a host's op can be per target too. */
    public interface PerTarget extends Op
    {
        void apply(EffectContext ctx, Ref<EntityStore> target);

        @Override
        default boolean run(EffectContext ctx)
        {
            int n = ctx.targetCount();
            for (int i = 0; i < n; i++)
            {
                Ref<EntityStore> t = ctx.targetAt(i);
                if (t == null || !t.isValid()) continue;
                ctx.target = t;
                apply(ctx, t);
            }
            ctx.target = null;
            return true;
        }
    }

    // ======================== Damage ========================
    /**
     * {@code { "Damage": { "Amount": "Damage * (1 + 0.25 * Charge)", "Cause": "Physical" } }}; bare = Amount.
     *
     * <p>Typed, as gen-4's {@code DealDamage}: {@code "Types": { "Primary": "Technique", "Shares": { "Technique": 0.7,
     * "Slashing": 0.3 } }} (a {@code DamageComposition}: one hit counted as several causes, split by the shares) and
     * {@code "Channel": "Technique"} (how the blow was delivered; the striker's {@code DamageProfile} adds its strength on that
     * channel, and channel-scoped defences and modifiers read it). The striker's cause modifiers, emission and primary typing
     * apply, and each emitted part is its own hit carrying its share of the composition.
     */
    public static final class DamageSpec implements OpSpec
    {
        public static final BuilderCodec<DamageSpec> CODEC = BuilderCodec.builder(DamageSpec.class, DamageSpec::new)
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .append(new KeyedCodec<>("Cause", Codec.STRING), (s, v) -> s.cause = v, s -> s.cause).add()
            .append(new KeyedCodec<>("Types", RawBsonArrayCodec.INSTANCE), (s, v) -> s.types = v, s -> s.types).add()
            .append(new KeyedCodec<>("Channel", Codec.STRING), (s, v) -> s.channel = v, s -> s.channel).add()
            .build();

        Formula amount;
        String cause, channel;
        org.bson.BsonValue types;

        @Override
        public Op link(Linker l)
        {
            Expr a = l.expr(amount);
            int c = l.causeIndex(cause);
            DamageComposition composition = TypedDamage.compile(l, types, channel);
            if (composition != null)
            {
                return (PerTarget) (ctx, t) ->
                {
                    float v = Math.max(0f, a.eval(ctx));
                    TypedDamage.queue(ctx, t, c, v, composition, credit(ctx, t));
                };
            }
            return (PerTarget) (ctx, t) ->
            {
                float v = a.eval(ctx);
                if (v > 0f) ctx.sinks().damage(t, credit(ctx, t), v, c, ctx.abilityIndex);
            };
        }

        /**
         * Who a hit on {@code t} is credited to: the caster, except when an owned construct strikes its
         * own caster. That hit is the construct's, because the engine cancels a player's damage on a player
         * in a world without PvP, themselves included, and a filter that let the caster through meant it.
         */
        private static Ref<EntityStore> credit(EffectContext ctx, Ref<EntityStore> t)
        {
            Ref<EntityStore> self = ctx.self;
            boolean construct = self != null && self.isValid() && !OwnedRoster.same(self, ctx.caster);
            return construct && OwnedRoster.same(t, ctx.caster) ? self : ctx.caster;
        }
    }

    // ======================== Heal / AddStat ========================
    /** {@code { "Heal": 10 }}. */
    public static final class HealSpec implements OpSpec
    {
        public static final BuilderCodec<HealSpec> CODEC = BuilderCodec.builder(HealSpec.class, HealSpec::new)
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .build();

        Formula amount;

        @Override
        public Op link(Linker l)
        {
            Expr a = l.expr(amount);
            return (PerTarget) (ctx, t) -> ctx.sinks().stat(t, DefaultEntityStatTypes.getHealth(), a.eval(ctx));
        }
    }

    /** {@code { "AddStat": { "Stat": "CursedEnergy", "Amount": -5 } }}. */
    public static final class AddStatSpec implements OpSpec
    {
        public static final BuilderCodec<AddStatSpec> CODEC = BuilderCodec.builder(AddStatSpec.class, AddStatSpec::new)
            .append(new KeyedCodec<>("Stat", Codec.STRING), (s, v) -> s.stat = v, s -> s.stat).add()
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .build();

        String stat;
        Formula amount;

        @Override
        public Op link(Linker l)
        {
            int index = l.statIndex(stat);
            Expr a = l.expr(amount);
            return (PerTarget) (ctx, t) -> ctx.sinks().stat(t, index, a.eval(ctx));
        }
    }

    // ======================== Knockback ========================
    /**
     * {@code { "Knockback": 2 }} or {@code { "Knockback": { "Strength": 6, "Up": 3, "From": "Self" } }}: away from From.
     *
     * <p>Or the native weapons' form, aimed in the caster's frame rather than along the line between the two:
     * {@code { "Knockback": { "Direction": { "X": -2, "Y": 1, "Z": -1 }, "Force": 12, "Set": true, "Config": {...},
     * "Interrupt": true } }}. As in a vanilla {@code DamageEntity}: X is to the caster's right, Y up, Z negative is
     * forward (away from the caster); the direction is normalised and scaled by {@code Force}. {@code Set} replaces
     * the target's velocity (a mace's {@code VelocityType: Set}) instead of adding to it. {@code Config} is the
     * engine's {@code VelocityConfig} (default the vanilla swings': resistances 0.99/0.98 air, 0.94/0.3 ground,
     * threshold 3, linear). {@code Interrupt} also hit-interrupts the target ({@code HitInterrupt}).
     */
    public static final class KnockbackSpec implements OpSpec
    {
        public static final BuilderCodec<KnockbackSpec> CODEC = BuilderCodec.builder(KnockbackSpec.class, KnockbackSpec::new)
            .append(new KeyedCodec<>("Strength", Formula.CODEC), (s, v) -> s.strength = v, s -> s.strength).add()
            .append(new KeyedCodec<>("Up", Formula.CODEC), (s, v) -> s.up = v, s -> s.up).add()
            .append(new KeyedCodec<>("From", Codec.STRING), (s, v) -> s.from = v, s -> s.from).add()
            .append(new KeyedCodec<>("Direction", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.direction = v, s -> s.direction).add()
            .append(new KeyedCodec<>("Force", Formula.CODEC), (s, v) -> s.force = v, s -> s.force).add()
            .append(new KeyedCodec<>("Set", Codec.BOOLEAN), (s, v) -> s.set = v, s -> s.set).add()
            .append(new KeyedCodec<>("Config", RawBsonArrayCodec.INSTANCE), (s, v) -> s.config = v, s -> s.config).add()
            .append(new KeyedCodec<>("Interrupt", Codec.BOOLEAN), (s, v) -> s.interrupt = v, s -> s.interrupt).add()
            .append(new KeyedCodec<>("NpcScale", Formula.CODEC), (s, v) -> s.npcScale = v, s -> s.npcScale).add()
            .build();

        Formula strength, up, force, npcScale;
        String from;
        Map<String, Formula> direction;
        boolean set, interrupt;
        org.bson.BsonValue config;

        @Override
        public Op link(Linker l)
        {
            PerTarget push;
            if (direction != null || force != null)
            {
                if (strength != null || up != null || from != null) l.error("Knockback is Strength/Up/From, or Direction/Force, not both");
                Map<String, Formula> d = direction != null ? direction : Map.of();
                for (String k : d.keySet())
                {
                    if (!k.equals("X") && !k.equals("Y") && !k.equals("Z")) l.error("Direction is { \"X\", \"Y\", \"Z\" }");
                }
                Formula z = d.containsKey("Z") ? d.get("Z") : Formula.from(new org.bson.BsonDouble(-1));
                push = new Aimed(l.expr(d.get("X"), Expr.ZERO), l.expr(d.get("Y"), Expr.ZERO), l.expr(z, Expr.of(-1f)),
                    l.expr(force, Expr.of(4f)), set, velocityConfig(l, config));
            }
            else
            {
                if (config != null || set) l.error("Set and Config belong to the Direction/Force form");
                int fromSubject = "Owner".equals(from) || "Caster".equals(from) ? Symbol.S_OWNER : Symbol.S_SELF;
                push = new Push(l.expr(strength), l.expr(up, Expr.ZERO), fromSubject, false, Expr.ZERO, l.optionalExpr(npcScale));
            }
            if (!interrupt) return push;
            PerTarget hit = HitInterrupt.LINKED;
            return (PerTarget) (ctx, t) ->
            {
                push.apply(ctx, t);
                hit.apply(ctx, t);
            };
        }

        /** The engine's VelocityConfig, or the vanilla weapon swings' when absent. */
        static VelocityConfig velocityConfig(Linker l, @Nullable org.bson.BsonValue config)
        {
            if (config != null)
            {
                if (!config.isDocument()) l.error("Config is the engine's VelocityConfig object");
                else
                {
                    try
                    {
                        return VelocityConfig.CODEC.decode(config.asDocument(), EmptyExtraInfo.EMPTY);
                    }
                    catch (RuntimeException e)
                    {
                        l.error("Config: " + e.getMessage());
                    }
                }
            }
            VelocityConfig c = new VelocityConfig();
            c.setAirResistance(0.99f);
            c.setAirResistanceMax(0.98f);
            c.setGroundResistance(0.94f);
            c.setGroundResistanceMax(0.3f);
            c.setThreshold(3f);
            c.setStyle(VelocityThresholdStyle.Linear);
            return c;
        }
    }

    /** The native weapons' knockback: a direction in the caster's flat frame (X right, Y up, Z negative forward). */
    record Aimed(Expr x, Expr y, Expr z, Expr force, boolean set, VelocityConfig config) implements PerTarget
    {
        private static final ThreadLocal<Vector3d> DIR = ThreadLocal.withInitial(Vector3d::new);

        @Override
        public void apply(EffectContext ctx, Ref<EntityStore> t)
        {
            if (OwnedRoster.same(ctx.caster, t)) return;
            Vector3d d = DIR.get();
            if (!ctx.facing(ctx.caster, d)) d.set(0, 0, 1);
            d.y = 0;
            double len = Math.sqrt(d.x * d.x + d.z * d.z);
            if (len < 1e-4) d.set(0, 0, 1);
            else d.mul(1.0 / len);
            float r = x.eval(ctx), u = y.eval(ctx), f = -z.eval(ctx);
            // Right of a horizontal heading (x, z) is (-z, x).
            double vx = d.x * f - d.z * r, vz = d.z * f + d.x * r;
            double n = Math.sqrt(vx * vx + u * u + vz * vz);
            if (n < 1e-4) return;
            double k = force.eval(ctx) / n;
            ctx.sinks().velocity(t, (float) (vx * k), (float) (u * k), (float) (vz * k), set, config);
        }
    }

    /**
     * {@code { "HitInterrupt": true }}: the vanilla hit reaction ({@code DamageEntityParent_Hit_Interrupt}). On a target
     * that can flinch ({@code Hit_Interrupt_Eligible}) and is not already flinching, enraged or recovering: its
     * attack ({@code Attack}-tagged chains and its ability7 casts) is cut, it is stunned and stops walking
     * ({@code Hit_Interrupt_Stunned}, {@code Hit_Interrupt_Flinch}), and two reactions in quick succession earn it
     * {@code Hit_Interrupt_Recovery_Pending}, so it cannot be locked down.
     */
    public static final class HitInterruptSpec implements OpSpec
    {
        public static final BuilderCodec<HitInterruptSpec> CODEC = BuilderCodec.builder(HitInterruptSpec.class, HitInterruptSpec::new)
            .append(new KeyedCodec<>("On", Codec.BOOLEAN), (s, v) -> s.on = v, s -> s.on).add()
            .build();

        boolean on = true;

        @Override
        public Op link(Linker l) {
            return on ? HitInterrupt.LINKED : (PerTarget) (ctx, t) -> {};
        }
    }

    /** The vanilla hit reaction, by effect id (resolved on first use, so a reload re-reads them). */
    static final class HitInterrupt implements PerTarget
    {
        static final HitInterrupt LINKED = new HitInterrupt();
        private static final String[] BLOCKING = { "Hit_Interrupt_Flinch", "Hit_Interrupt_Enraged", "Hit_Interrupt_Recovery_Pending" };

        @Override
        public void apply(EffectContext ctx, Ref<EntityStore> t)
        {
            if (OwnedRoster.same(ctx.caster, t) || !ctx.hasEffect(t, effect("Hit_Interrupt_Eligible"))) return;
            for (String id : BLOCKING)
            {
                if (ctx.hasEffect(t, effect(id))) return;
            }
            InteractionManager manager = ctx.access.getComponent(t, InteractionModule.get().getInteractionManagerComponent());
            if (manager != null)
            {
                int attack = AssetRegistry.getOrCreateTagIndex("Attack");
                for (InteractionChain chain : manager.getChains().values().toArray(InteractionChain[]::new))
                {
                    if (chain.getInitialRootInteraction().getData().getExpandedTagIndexes().contains(attack)) manager.cancelChains(chain);
                }
            }
            Casts.endAll(ctx.store, ctx.access, t, EndReason.Interrupted);
            apply(ctx, t, "Hit_Interrupt_Stunned");
            apply(ctx, t, "Hit_Interrupt_Flinch");
            int a = effect("Hit_Interrupt_Recent_Reaction_A"), b = effect("Hit_Interrupt_Recent_Reaction_B");
            if (ctx.hasEffect(t, a) && ctx.hasEffect(t, b))
            {
                ctx.sinks().effect(t, ctx.caster, a, Sinks.REMOVE_EFFECT);
                ctx.sinks().effect(t, ctx.caster, b, Sinks.REMOVE_EFFECT);
                apply(ctx, t, "Hit_Interrupt_Recovery_Pending");
            }
            else apply(ctx, t, ctx.hasEffect(t, a) ? "Hit_Interrupt_Recent_Reaction_B" : "Hit_Interrupt_Recent_Reaction_A");
        }

        private static void apply(EffectContext ctx, Ref<EntityStore> t, String id)
        {
            int index = effect(id);
            if (index >= 0) ctx.sinks().effect(t, ctx.caster, index, -1f);
        }

        private static int effect(String id)
        {
            int index = EntityEffect.getAssetMap().getIndex(id);
            return index == Integer.MIN_VALUE ? -1 : index;
        }
    }

    /**
     * {@code { "Pull": { "Toward": "Self", "Time": 0.35 } }} (arrive in Time) or {@code { "Pull": { "Strength": 8 } }}.
     * {@code Stop}: nearer than this the target is held still instead of pulled (a well's eye);
     * {@code MinSpeed}/{@code MaxSpeed} clamp a timed pull, so the far edge is not yanked and the
     * last stretch does not crawl.
     */
    public static final class PullSpec implements OpSpec
    {
        public static final BuilderCodec<PullSpec> CODEC = BuilderCodec.builder(PullSpec.class, PullSpec::new)
            .append(new KeyedCodec<>("Toward", Codec.STRING), (s, v) -> s.toward = v, s -> s.toward).add()
            .append(new KeyedCodec<>("Strength", Formula.CODEC), (s, v) -> s.strength = v, s -> s.strength).add()
            .append(new KeyedCodec<>("Time", Formula.CODEC), (s, v) -> s.time = v, s -> s.time).add()
            .append(new KeyedCodec<>("Stop", Formula.CODEC), (s, v) -> s.stop = v, s -> s.stop).add()
            .append(new KeyedCodec<>("MinSpeed", Formula.CODEC), (s, v) -> s.minSpeed = v, s -> s.minSpeed).add()
            .append(new KeyedCodec<>("MaxSpeed", Formula.CODEC), (s, v) -> s.maxSpeed = v, s -> s.maxSpeed).add()
            .append(new KeyedCodec<>("NpcScale", Formula.CODEC), (s, v) -> s.npcScale = v, s -> s.npcScale).add()
            .build();

        String toward;
        Formula strength, time, stop, minSpeed, maxSpeed, npcScale;

        @Override
        public Op link(Linker l)
        {
            int subject = "Owner".equals(toward) || "Caster".equals(toward) ? Symbol.S_OWNER : Symbol.S_SELF;
            return new Push(l.expr(strength, Expr.ZERO), Expr.ZERO, subject, true, l.expr(time, Expr.ZERO),
                l.expr(stop, Expr.ZERO), l.expr(minSpeed, Expr.ZERO), l.optionalExpr(maxSpeed), l.optionalExpr(npcScale));
        }
    }

    /** Knockback (away) and pull (toward), one op: a velocity along the line between From and the target. */
    record Push(Expr strength, Expr up, int fromSubject, boolean toward, Expr time, Expr stop, Expr minSpeed, @Nullable Expr maxSpeed,
                @Nullable Expr npcScale)
        implements PerTarget
    {
        Push(Expr strength, Expr up, int fromSubject, boolean toward, Expr time, @Nullable Expr npcScale) {
            this(strength, up, fromSubject, toward, time, Expr.ZERO, Expr.ZERO, null, npcScale);
        }

        private static final ThreadLocal<Vector3d> A = ThreadLocal.withInitial(Vector3d::new);
        private static final ThreadLocal<Vector3d> B = ThreadLocal.withInitial(Vector3d::new);

        @Override
        public void apply(EffectContext ctx, Ref<EntityStore> t)
        {
            Ref<EntityStore> from = ctx.subject(fromSubject);
            if (from == null || OwnedRoster.same(from, t)) return;
            Vector3d a = A.get(), b = B.get();
            if (!ctx.position(from, a) || !ctx.position(t, b)) return;
            double dx = b.x - a.x, dy = b.y - a.y, dz = b.z - a.z;
            if (toward)
            {
                dx = -dx;
                dy = -dy;
                dz = -dz;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (dist < stop.eval(ctx))
                {
                    ctx.sinks().velocity(t, 0f, 0f, 0f, true);
                    return;
                }
                float seconds = time.eval(ctx);
                if (seconds > 0f && dist > 1e-4)
                {
                    double speed = dist / seconds;
                    speed = Math.max(speed, minSpeed.eval(ctx));
                    if (maxSpeed != null) speed = Math.min(speed, maxSpeed.eval(ctx));
                    double k = speed / dist;
                    ctx.sinks().velocity(t, (float) (dx * k), (float) (dy * k), (float) (dz * k), true);
                    return;
                }
            }
            double len = Math.sqrt(dx * dx + (toward ? dy * dy : 0) + dz * dz);
            if (len < 1e-4) return;
            float s = strength.eval(ctx);
            float x = (float) (dx / len * s), z = (float) (dz / len * s);
            float y = toward ? (float) (dy / len * s) : up.eval(ctx);
            // An unconfigured Add reaches an NPC pre-scaled to about a twenty-third of its horizontal; NpcScale gives it back.
            if (npcScale != null && ctx.access.getComponent(t, NPCComponent.getComponentType()) != null)
            {
                float k = npcScale.eval(ctx);
                x *= k;
                z *= k;
            }
            ctx.sinks().velocity(t, x, y, z, false);
        }
    }

    // ======================== Velocity ========================
    /**
     * {@code { "Velocity": { "Forward": 20, "Up": 2, "Right": 0, "Set": true, "Facing": "Self" } }} — relative to
     * the Facing subject's look (default the caster), applied to every target. A dash is
     * {@code Select Self} then this.
     */
    public static final class VelocitySpec implements OpSpec
    {
        public static final BuilderCodec<VelocitySpec> CODEC = BuilderCodec.builder(VelocitySpec.class, VelocitySpec::new)
            .append(new KeyedCodec<>("Forward", Formula.CODEC), (s, v) -> s.forward = v, s -> s.forward).add()
            .append(new KeyedCodec<>("Up", Formula.CODEC), (s, v) -> s.up = v, s -> s.up).add()
            .append(new KeyedCodec<>("Right", Formula.CODEC), (s, v) -> s.right = v, s -> s.right).add()
            .append(new KeyedCodec<>("Set", Codec.BOOLEAN), (s, v) -> s.set = v, s -> s.set).add()
            .append(new KeyedCodec<>("Flat", Codec.BOOLEAN), (s, v) -> s.flat = v, s -> s.flat).add()
            .append(new KeyedCodec<>("Facing", Codec.STRING), (s, v) -> s.facing = v, s -> s.facing).add()
            .build();

        Formula forward, up, right;
        boolean set;
        boolean flat = true;
        String facing;

        @Override
        public Op link(Linker l)
        {
            int subject = "Target".equals(facing) ? Symbol.S_TARGET : "Self".equals(facing) ? Symbol.S_SELF : Symbol.S_CASTER;
            return new VelocityOp(l.expr(forward, Expr.ZERO), l.expr(up, Expr.ZERO), l.expr(right, Expr.ZERO), set, flat, subject);
        }
    }

    record VelocityOp(Expr forward, Expr up, Expr right, boolean set, boolean flat, int facing) implements PerTarget
    {
        private static final ThreadLocal<Vector3d> DIR = ThreadLocal.withInitial(Vector3d::new);

        @Override
        public void apply(EffectContext ctx, Ref<EntityStore> t)
        {
            Vector3d d = DIR.get();
            if (!ctx.facing(ctx.subject(facing), d)) d.set(0, 0, 1);
            if (flat)
            {
                d.y = 0;
                double len = Math.sqrt(d.x * d.x + d.z * d.z);
                if (len > 1e-4) d.mul(1.0 / len);
            }
            float f = forward.eval(ctx), u = up.eval(ctx), r = right.eval(ctx);
            // Right of a horizontal heading (x, z) is (-z, x).
            float x = (float) (d.x * f - d.z * r);
            float y = (float) (d.y * f) + u;
            float z = (float) (d.z * f + d.x * r);
            ctx.sinks().velocity(t, x, y, z, set);
        }
    }

    // ======================== Effect / Status ========================
    /** {@code { "Effect": "Burn" }} or {@code { "Effect": { "Id": "Burn", "Seconds": 4 } }} — a native entity effect. */
    public static final class EffectSpec implements OpSpec
    {
        public static final BuilderCodec<EffectSpec> CODEC = BuilderCodec.builder(EffectSpec.class, EffectSpec::new)
            .append(new KeyedCodec<>("Id", Codec.STRING), (s, v) -> s.id = v, s -> s.id).add()
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Stacks", Formula.CODEC), (s, v) -> s.stacks = v, s -> s.stacks).add()
            .build();

        String id;
        Formula seconds;
        /**
         * Build-up toward the effect ({@code EffectStacks}: the effect's own stack config owns the ceiling and the
         * trigger point): each application adds this many, and the effect goes on once the count reaches its trigger.
         */
        Formula stacks;

        @Override
        public Op link(Linker l)
        {
            int index = l.effectIndex(id);
            Expr secs = l.expr(seconds, Expr.of(-1f));
            Expr build = l.optionalExpr(stacks);
            return (PerTarget) (ctx, t) ->
            {
                if (build != null)
                {
                    int count = Math.round(build.eval(ctx));
                    if (count <= 0) return;
                    ctx.sinks().witness(t, ctx.caster, ctx.abilityIndex);
                    // The meter needs a command buffer, which every system-driven hook has; one run from the flush adds nothing.
                    if (!(ctx.access instanceof com.hypixel.hytale.component.CommandBuffer<EntityStore> cb)) return;
                    if (!me.antir.abilityframework.builtin.effectExtension.api.EffectStacks.addAndCheckTrigger(t, ctx.store, cb, index, 0, count)) return;
                }
                ctx.sinks().effect(t, ctx.caster, index, secs.eval(ctx));
                ctx.sinks().witness(t, ctx.caster, ctx.abilityIndex);
            };
        }
    }

    /** {@code { "RemoveEffect": "Burn" }}: takes a native entity effect off (an infinite one put on with {@code Effect}). */
    public static final class RemoveEffectSpec implements OpSpec
    {
        public static final BuilderCodec<RemoveEffectSpec> CODEC = BuilderCodec.builder(RemoveEffectSpec.class, RemoveEffectSpec::new)
            .append(new KeyedCodec<>("Id", Codec.STRING), (s, v) -> s.id = v, s -> s.id).add()
            .build();

        String id;

        @Override
        public Op link(Linker l)
        {
            int index = l.effectIndex(id);
            return (PerTarget) (ctx, t) -> ctx.sinks().effect(t, ctx.caster, index, Sinks.REMOVE_EFFECT);
        }
    }

    /**
     * {@code { "Status": "SureHit" }} or {@code { "Status": { "Id": "Blue_Attuned", "Stacks": 1, "Seconds": 5 } }}.
     * {@code Seconds} 0 or less = until cleared. {@code "Decay": 60} loses one stack every 60 seconds
     * (adding stacks restarts that clock).
     */
    public static final class StatusSpec implements OpSpec
    {
        public static final BuilderCodec<StatusSpec> CODEC = BuilderCodec.builder(StatusSpec.class, StatusSpec::new)
            .append(new KeyedCodec<>("Id", Codec.STRING), (s, v) -> s.id = v, s -> s.id).add()
            .append(new KeyedCodec<>("Stacks", Formula.CODEC), (s, v) -> s.stacks = v, s -> s.stacks).add()
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Decay", Formula.CODEC), (s, v) -> s.decay = v, s -> s.decay).add()
            .append(new KeyedCodec<>("Replace", Codec.BOOLEAN), (s, v) -> s.replace = v, s -> s.replace).add()
            .build();

        String id;
        Formula stacks, seconds, decay;
        /** Clears what is there first: the status ends up exactly {@code Stacks} for {@code Seconds} (a mark set, not topped up). */
        boolean replace;

        @Override
        public Op link(Linker l)
        {
            int sid = l.intern(id);
            if (Statuses.family(sid) != null)
            {
                l.error("'" + id + "' names a family of statuses; put one of its members");
                return ctx -> true;
            }
            StatusType<?> typed = Statuses.type(sid);
            if (typed != null) return typed(l, typed);
            Expr n = l.expr(stacks, Expr.ONE);
            Expr secs = l.expr(seconds, Expr.of(5f));
            Expr perStack = l.optionalExpr(decay);
            boolean fresh = replace;
            return (PerTarget) (ctx, t) ->
            {
                if (fresh) ctx.sinks().status(t, sid, Integer.MIN_VALUE, 0L);
                float s = secs.eval(ctx);
                long expire = s > 0f ? ctx.now + ctx.ticks(s) : Long.MAX_VALUE;
                long decayTicks = perStack != null ? Math.max(1L, ctx.ticks(perStack.eval(ctx))) : 0L;
                int add = Math.round(n.eval(ctx));
                ctx.sinks().status(t, sid, add, expire, decayTicks);
                if (add > 0) ctx.sinks().witness(t, ctx.caster, ctx.abilityIndex);
            };
        }

        /**
         * A typed status in its default shape. It has no stacks; {@code Seconds} only where the status
         * takes a deadline ({@code Held}), and a load error anywhere else rather than a silent no-op.
         */
        private Op typed(Linker l, StatusType<?> type)
        {
            if (stacks != null || decay != null) l.error("'" + id + "' is a typed status: it has no Stacks or Decay");
            if (seconds != null && !type.held()) l.error("'" + id + "' has no deadline, so Seconds would do nothing");
            Expr secs = type.held() ? l.expr(seconds, Expr.of(5f)) : Expr.ZERO;
            return (PerTarget) (ctx, t) ->
            {
                Status s = type.create();
                if (s instanceof Held h)
                {
                    float v = secs.eval(ctx);
                    if (v > 0f) h.until(ctx.now + Math.max(1L, ctx.ticks(v)));
                }
                ctx.sinks().putStatus(t, type, s);
                ctx.sinks().witness(t, ctx.caster, ctx.abilityIndex);
            };
        }
    }

    /** {@code { "ClearStatus": "SureHit" }}. A family name clears every member. */
    public static final class ClearStatusSpec implements OpSpec
    {
        public static final BuilderCodec<ClearStatusSpec> CODEC = BuilderCodec.builder(ClearStatusSpec.class, ClearStatusSpec::new)
            .append(new KeyedCodec<>("Id", Codec.STRING), (s, v) -> s.id = v, s -> s.id).add()
            .build();

        String id;

        @Override
        public Op link(Linker l)
        {
            int sid = l.intern(id);
            StatusType<?> typed = Statuses.type(sid);
            if (typed != null) return (PerTarget) (ctx, t) -> ctx.sinks().removeStatus(t, typed);
            Statuses.Family family = Statuses.family(sid);
            if (family != null)
            {
                return (PerTarget) (ctx, t) ->
                {
                    for (StatusType<?> member : family.members()) ctx.sinks().removeStatus(t, member);
                };
            }
            return (PerTarget) (ctx, t) -> ctx.sinks().status(t, sid, Integer.MIN_VALUE, 0L);
        }
    }
}
