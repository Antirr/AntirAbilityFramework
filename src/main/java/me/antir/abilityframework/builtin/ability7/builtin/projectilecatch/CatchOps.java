package me.antir.abilityframework.builtin.ability7.builtin.projectilecatch;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.op.OpSpec;
import me.antir.abilityframework.builtin.ability7.runtime.Op;

/**
 * {@code { "CatchProjectiles": 15 }} or
 * {@code { "CatchProjectiles": { "Seconds", "Hold", "Radius", "Reach", "HalfSpeed", "Sway", "Widen", "Turn", "Linger" } }}, on every
 * selected target, or on Self when nothing is selected (so a move can raise it bare, and an owned field entity
 * can keep it on its owner after {@code { "Select": "Owner" }}).
 *
 * <ul>
 * <li>{@code Seconds}: a deadline (none = until cleared or the cast ends).</li>
 * <li>{@code Hold} (default true): lasts while the cast that raised it runs, so from an instant move
 *     pass {@code false} with {@code Seconds}.</li>
 * <li>{@code Radius} (default 4): blocks from the wearer past which a frozen projectile flies again.</li>
 * <li>{@code Reach} (default 2): blocks out from the hitbox a slow projectile stops at.</li>
 * <li>{@code HalfSpeed} (default 40): speed in blocks per second that stops half as far out; 0 = speed
 *     does not matter. A full-charge bow arrow (50) stops at about 0.9 with the defaults.</li>
 * <li>{@code Sway} (default 0.75): how far out a walking wearer starts pushing frozen projectiles; the
 *     nearer they hang, the more they move and turn.</li>
 * <li>{@code Widen} (default false): {@code Reach} and {@code Radius} grow by whatever the wearer's
 *     {@code Repel} field has been widened ({@code WidenRepel}), so the catch keeps pace with it.</li>
 * <li>{@code Turn} (default 1): how much a projectile pushed around the wearer turns with the push.</li>
 * <li>{@code Linger} (default 0 = no limit): seconds a frozen projectile hangs before it flies anyway.</li>
 * </ul>
 * Dropping the field releases everything it holds.
 */
public final class CatchOps
{
    private CatchOps() {}

    public static final class CatchSpec implements OpSpec
    {
        public static final BuilderCodec<CatchSpec> CODEC = BuilderCodec.builder(CatchSpec.class, CatchSpec::new)
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Hold", Codec.BOOLEAN), (s, v) -> s.hold = v, s -> s.hold).add()
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Reach", Formula.CODEC), (s, v) -> s.reach = v, s -> s.reach).add()
            .append(new KeyedCodec<>("HalfSpeed", Formula.CODEC), (s, v) -> s.halfSpeed = v, s -> s.halfSpeed).add()
            .append(new KeyedCodec<>("Sway", Formula.CODEC), (s, v) -> s.sway = v, s -> s.sway).add()
            .append(new KeyedCodec<>("Widen", Codec.BOOLEAN), (s, v) -> s.widen = v, s -> s.widen).add()
            .append(new KeyedCodec<>("Turn", Formula.CODEC), (s, v) -> s.turn = v, s -> s.turn).add()
            .append(new KeyedCodec<>("Linger", Formula.CODEC), (s, v) -> s.linger = v, s -> s.linger).add()
            .build();

        Formula seconds, radius, reach, halfSpeed, sway, turn, linger;
        Boolean hold, widen;

        @Override
        public Op link(Linker l)
        {
            Expr secs = l.optionalExpr(seconds);
            Expr out = l.expr(radius, Expr.of(4f));
            Expr stop = l.expr(reach, Expr.of(2f));
            Expr half = l.expr(halfSpeed, Expr.of(40f));
            Expr push = l.expr(sway, Expr.of(0.75f));
            Expr swing = l.expr(turn, Expr.of(1f));
            Expr hang = l.expr(linger, Expr.of(0f));
            boolean held = hold == null || hold;
            boolean widens = widen != null && widen;
            return ctx ->
            {
                ProjectileCatch field = ProjectileCatch.raised(hang.eval(ctx), out.eval(ctx), swing.eval(ctx),
                    stop.eval(ctx), half.eval(ctx), push.eval(ctx), widens);
                if (secs != null)
                {
                    float s = secs.eval(ctx);
                    if (s > 0f) field.until(ctx.now + Math.max(1L, ctx.ticks(s)));
                }
                if (held && ctx.castLane != null && ctx.owned == null) field.bind(ctx.lane, ctx.castId);
                int n = ctx.targetCount();
                if (n == 0) ctx.sinks().putStatus(ctx.self, Ability7ProjectileCatchModule.CATCH, field);
                for (int i = 0; i < n; i++)
                {
                    Ref<EntityStore> target = ctx.targetAt(i);
                    if (target != null && target.isValid()) ctx.sinks().putStatus(target, Ability7ProjectileCatchModule.CATCH, (ProjectileCatch) field.clone());
                }
                return true;
            };
        }
    }
}
