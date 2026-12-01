package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.EmptyExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.protocol.VelocityThresholdStyle;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.modules.splitvelocity.VelocityConfig;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ops a melee kit and a dodge need: a dash with the engine's own slide physics, i-frames, and
 * animations (including picking a clip by the direction the caster is moving).
 */
public final class CombatOps
{
    private CombatOps() {}

    /** Where an op acts: the running entity (default) or every selected target. */
    private static boolean targets(Linker l, @Nullable String to)
    {
        if (to == null || to.equals("Self")) return false;
        if (to.equals("Targets")) return true;
        l.error("To is Self or Targets");
        return false;
    }

    private static void each(EffectContext ctx, boolean toTargets, java.util.function.Consumer<Ref<EntityStore>> body)
    {
        if (!toTargets)
        {
            if (ctx.self != null && ctx.self.isValid()) body.accept(ctx.self);
            return;
        }
        for (int i = 0; i < ctx.targetCount(); i++)
        {
            Ref<EntityStore> t = ctx.targetAt(i);
            if (t == null || !t.isValid()) continue;
            ctx.target = t;
            body.accept(t);
        }
        ctx.target = null;
    }

    // ======================== Dash ========================
    /**
     * {@code { "Dash": { "Direction": "Movement", "Force": 16, "Up": 2 } }}. A launch the client slides
     * out with the engine's resistances (the native dodge), not a teleport.
     * <ul>
     *   <li>{@code Direction}: {@code Movement} (the held WASD direction; facing when standing still,
     *   default), {@code Look} (where the head points, pitch included) or {@code Facing} (flat).</li>
     *   <li>{@code Force} blocks per second along it; {@code Up} added straight up.</li>
     *   <li>{@code CancelMomentum} (default true) zeroes the current motion first, so a fall does not
     *   swallow an air dash.</li>
     *   <li>{@code Config}: the engine's {@code VelocityConfig}; defaults to the native dodge's.</li>
     *   <li>{@code To}: {@code Self} (default) or {@code Targets}.</li>
     * </ul>
     */
    public static final class DashSpec implements OpSpec
    {
        public static final BuilderCodec<DashSpec> CODEC = BuilderCodec.builder(DashSpec.class, DashSpec::new)
            .append(new KeyedCodec<>("Direction", Codec.STRING), (s, v) -> s.direction = v, s -> s.direction).add()
            .append(new KeyedCodec<>("Force", Formula.CODEC), (s, v) -> s.force = v, s -> s.force).add()
            .append(new KeyedCodec<>("Up", Formula.CODEC), (s, v) -> s.up = v, s -> s.up).add()
            .append(new KeyedCodec<>("CancelMomentum", Codec.BOOLEAN), (s, v) -> s.cancelMomentum = v, s -> s.cancelMomentum).add()
            .append(new KeyedCodec<>("Config", RawBsonArrayCodec.INSTANCE), (s, v) -> s.config = v, s -> s.config).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String direction = "Movement", to;
        Formula force, up;
        boolean cancelMomentum = true;
        BsonValue config;

        @Override
        public Op link(Linker l)
        {
            int mode = switch (direction)
            {
                case "Movement" -> DashOp.MOVEMENT;
                case "Look" -> DashOp.LOOK;
                case "Facing" -> DashOp.FACING;
                default ->
                {
                    l.error("Direction is Movement, Look or Facing");
                    yield DashOp.MOVEMENT;
                }
            };
            VelocityConfig vc = dodgeConfig();
            if (config != null)
            {
                if (!config.isDocument()) l.error("Config is the engine's VelocityConfig object");
                else
                {
                    try
                    {
                        vc = VelocityConfig.CODEC.decode(config.asDocument(), EmptyExtraInfo.EMPTY);
                    }
                    catch (RuntimeException e)
                    {
                        l.error("Config: " + e.getMessage());
                    }
                }
            }
            return new DashOp(mode, l.expr(force, Expr.of(16f)), l.expr(up, Expr.ZERO), cancelMomentum, vc, targets(l, to));
        }

        /** The native dodge's slide (Daggers_Bash): resistances 0.97/0.96 air, 0.94/0.82 ground, threshold 5, exponential. */
        private static VelocityConfig dodgeConfig()
        {
            VelocityConfig c = new VelocityConfig();
            c.setAirResistance(0.97f);
            c.setAirResistanceMax(0.96f);
            c.setGroundResistance(0.94f);
            c.setGroundResistanceMax(0.82f);
            c.setThreshold(5f);
            c.setStyle(VelocityThresholdStyle.Exp);
            return c;
        }
    }

    record DashOp(int mode, Expr force, Expr up, boolean cancelMomentum, VelocityConfig config, boolean toTargets) implements Op
    {
        static final int MOVEMENT = 0, LOOK = 1, FACING = 2;
        private static final ThreadLocal<Vector3d> DIR = ThreadLocal.withInitial(Vector3d::new);

        @Override
        public boolean run(EffectContext ctx)
        {
            each(ctx, toTargets, ref ->
            {
                Vector3d d = DIR.get();
                if (mode == MOVEMENT && ctx.moving(ref, d)) d.y = 0;
                else if (ctx.facing(ref, d))
                {
                    if (mode != LOOK) d.y = 0;
                }
                else d.set(0, 0, 1);
                double len = d.length();
                if (len < 1e-4) return;
                d.mul(1.0 / len);
                float f = force.eval(ctx), u = up.eval(ctx);
                ctx.sinks().velocity(ref, (float) (d.x * f), (float) (d.y * f) + u, (float) (d.z * f), cancelMomentum, config);
            });
            return true;
        }
    }

    // ======================== Invulnerable ========================
    /** {@code { "Invulnerable": 0.25 }} or {@code { "Invulnerable": { "Seconds": 0.25, "To": "Targets" } }}: i-frames. */
    public static final class InvulnerableSpec implements OpSpec
    {
        public static final BuilderCodec<InvulnerableSpec> CODEC = BuilderCodec.builder(InvulnerableSpec.class, InvulnerableSpec::new)
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        Formula seconds;
        String to;

        @Override
        public Op link(Linker l)
        {
            Expr secs = l.expr(seconds, Expr.of(0.25f));
            boolean toTargets = targets(l, to);
            return ctx ->
            {
                each(ctx, toTargets, ref -> ctx.sinks().invulnerable(ref, ctx.now + Math.max(1L, ctx.ticks(secs.eval(ctx)))));
                return true;
            };
        }
    }

    // ======================== Animation ========================
    /**
     * {@code { "Animation": "GuardBash" }} or
     * {@code { "Animation": { "Id": "GuardBash", "Set": "Shield", "Clear": 0.6 } }}. {@code Set} is an
     * item animation set ({@code Server/Item/Animations/<Set>.json}); without it the entity's own model
     * animations are used. {@code Directional} picks the clip by the way the caster is moving relative to
     * where it faces: {@code { "Forward": "DashForward", "Back": "DashBackward", "Left": "DashLeft",
     * "Right": "DashRight" }}; standing still plays {@code Id} (or Forward). {@code Clear} stops the slot
     * after that many seconds; {@code "Stop": true} just stops the slot (end a looping pose). {@code Slot}:
     * Action (default), Movement, Face, Emote, Status.
     */
    public static final class AnimationSpec implements OpSpec
    {
        public static final BuilderCodec<AnimationSpec> CODEC = BuilderCodec.builder(AnimationSpec.class, AnimationSpec::new)
            .append(new KeyedCodec<>("Id", Codec.STRING), (s, v) -> s.id = v, s -> s.id).add()
            .append(new KeyedCodec<>("Set", Codec.STRING), (s, v) -> s.set = v, s -> s.set).add()
            .append(new KeyedCodec<>("Slot", Codec.STRING), (s, v) -> s.slot = v, s -> s.slot).add()
            .append(new KeyedCodec<>("Directional", new com.hypixel.hytale.codec.codecs.map.MapCodec<>(Codec.STRING, LinkedHashMap::new, false)),
                (s, v) -> s.directional = v, s -> s.directional).add()
            .append(new KeyedCodec<>("Clear", Formula.CODEC), (s, v) -> s.clear = v, s -> s.clear).add()
            .append(new KeyedCodec<>("Stop", Codec.BOOLEAN), (s, v) -> s.stop = v, s -> s.stop).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String id, set, slot, to;
        Map<String, String> directional;
        Formula clear;
        boolean stop;

        @Override
        public Op link(Linker l)
        {
            AnimationSlot s = AnimationSlot.Action;
            if (slot != null)
            {
                try
                {
                    s = AnimationSlot.valueOf(slot);
                }
                catch (IllegalArgumentException e)
                {
                    l.error("unknown animation Slot '" + slot + "'");
                }
            }
            String[] byDirection = new String[5];
            if (directional != null)
            {
                for (Map.Entry<String, String> e : directional.entrySet())
                {
                    int d = switch (e.getKey())
                    {
                        case "Forward" -> EffectContext.DIR_FORWARD;
                        case "Back" -> EffectContext.DIR_BACK;
                        case "Left" -> EffectContext.DIR_LEFT;
                        case "Right" -> EffectContext.DIR_RIGHT;
                        default ->
                        {
                            l.error("Directional keys are Forward, Back, Left, Right");
                            yield -1;
                        }
                    };
                    if (d >= 0) byDirection[d] = l.text(e.getValue());
                }
            }
            String idle = id != null ? l.text(id) : byDirection[EffectContext.DIR_FORWARD];
            if (stop) return new AnimationOp(s, null, byDirection, false, null, targets(l, to), true);
            if (idle == null) l.error("Animation needs an Id (or Directional.Forward); \"\" plays nothing");
            byDirection[EffectContext.DIR_NONE] = idle;
            for (int i = 1; i < byDirection.length; i++)
            {
                if (byDirection[i] == null) byDirection[i] = idle;
            }
            return new AnimationOp(s, set != null ? l.text(set) : null, byDirection, directional != null, l.optionalExpr(clear), targets(l, to), false);
        }
    }

    record AnimationOp(AnimationSlot slot, @Nullable String set, String[] byDirection, boolean directional, @Nullable Expr clear, boolean toTargets,
                       boolean stop) implements Op
    {
        @Override
        public boolean run(EffectContext ctx)
        {
            each(ctx, toTargets, ref ->
            {
                if (stop)
                {
                    AnimationUtils.stopAnimation(ref, slot, true, ctx.access);
                    return;
                }
                String clip = byDirection[directional ? ctx.direction(ref) : EffectContext.DIR_NONE];
                // Empty = no clip (a bundle whose caller animates the move itself).
                if (clip == null || clip.isEmpty()) return;
                A7World world = ctx.world();
                long token = world.played(ref, slot, clip, set, ctx.access);
                if (clear == null) return;
                long at = ctx.now + Math.max(1L, ctx.ticks(clear.eval(ctx)));
                // Only clears its OWN play: a newer clip on the slot (the next swing) is left alone.
                world.schedule(at, store -> world.clearIfLatest(ref, slot, token, store));
            });
            return true;
        }
    }
}
