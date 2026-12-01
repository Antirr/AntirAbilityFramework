package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.OwnedParts;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;

import javax.annotation.Nullable;

/**
 * An owned entity's {@code Pool}: the energy it holds, drained (or filled) per second, ending it Depleted when
 * empty. A domain's strength in a clash; a timer that a hit can feed.
 *
 * <pre>
 * { "Fuel": { "Add": 10 } }            { "Fuel": { "Set": "Latch" } }
 * { "Fuel": { "Paused": false } }      { "Fuel": { "Rate": -2, "To": "Targets" } }
 * </pre>
 *
 * <p>Terms on any subject: {@code Pool} (what it holds now), {@code Pool.Max}, {@code Pool.Fraction}; 0 for an
 * entity with no pool.
 */
public final class PoolOps
{
    private PoolOps() {}

    static void register(AbilityExtensions ext)
    {
        ext.op("Fuel", FuelSpec.CODEC, null);
        ext.op("Latch", LatchSpec.CODEC, "To");
        ext.term("Pool", (rest, subject) -> switch (rest)
        {
            case "" -> 0;
            case "Max" -> 1;
            case "Fraction" -> 2;
            default -> -1;
        }, PoolOps::read);
    }

    private static float read(EffectContext ctx, int subject, int index)
    {
        OwnedParts.Pool pool = pool(ctx, ctx.subject(subject));
        if (pool == null) return 0f;
        return switch (index)
        {
            case 0 -> pool.current(ctx.now, ctx.tps);
            case 1 -> pool.max;
            default -> pool.fraction(ctx.now, ctx.tps);
        };
    }

    @Nullable
    public static OwnedParts.Pool pool(EffectContext ctx, @Nullable Ref<EntityStore> who) {
        return who != null && who.isValid() ? ctx.access.getComponent(who, Ability7.poolType()) : null;
    }

    // ======================== Latch ========================
    /**
     * {@code { "Latch": "Target" }} pins this owned entity to the block's first target (a fish that bit someone), so an
     * {@code Orbit} with {@code Around: "Latched"} circles that body; {@code { "Latch": "None" }} lets go. Only an owned
     * entity's own hooks latch.
     */
    public static final class LatchSpec implements OpSpec
    {
        public static final BuilderCodec<LatchSpec> CODEC = BuilderCodec.builder(LatchSpec.class, LatchSpec::new)
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String to = "Target";

        @Override
        public Op link(Linker l)
        {
            boolean release = "None".equals(to);
            if (!release && !"Target".equals(to)) l.error("Latch is Target (the block's first target) or None");
            return ctx ->
            {
                if (ctx.owned == null) return true;
                if (release)
                {
                    ctx.owned.latched = null;
                    return true;
                }
                Ref<EntityStore> first = ctx.targetCount() > 0 ? ctx.targetAt(0) : ctx.target;
                if (first == null || !first.isValid()) return false;
                ctx.owned.latched = first;
                return true;
            };
        }
    }

    // ======================== Fuel ========================
    public static final class FuelSpec implements OpSpec
    {
        public static final BuilderCodec<FuelSpec> CODEC = BuilderCodec.builder(FuelSpec.class, FuelSpec::new)
            .append(new KeyedCodec<>("Add", Formula.CODEC), (s, v) -> s.add = v, s -> s.add).add()
            .append(new KeyedCodec<>("Set", Formula.CODEC), (s, v) -> s.set = v, s -> s.set).add()
            .append(new KeyedCodec<>("Rate", Formula.CODEC), (s, v) -> s.rate = v, s -> s.rate).add()
            .append(new KeyedCodec<>("Paused", Codec.BOOLEAN), (s, v) -> s.paused = v, s -> s.paused).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        Formula add, set, rate;
        Boolean paused;
        String to;

        @Override
        public Op link(Linker l)
        {
            if (add == null && set == null && rate == null && paused == null) l.error("Fuel says nothing: Add, Set, Rate or Paused");
            if (to != null && !to.equals("Self") && !to.equals("Targets")) l.error("Fuel's To is Self or Targets");
            Expr a = l.optionalExpr(add), s = l.optionalExpr(set), r = l.optionalExpr(rate);
            Boolean p = paused;
            boolean toTargets = "Targets".equals(to);
            return ctx ->
            {
                if (!toTargets)
                {
                    apply(ctx, pool(ctx, ctx.self), a, s, r, p);
                    return true;
                }
                for (int i = 0; i < ctx.targetCount(); i++)
                {
                    Ref<EntityStore> t = ctx.targetAt(i);
                    ctx.target = t;
                    apply(ctx, pool(ctx, t), a, s, r, p);
                }
                ctx.target = null;
                return true;
            };
        }

        private static void apply(EffectContext ctx, @Nullable OwnedParts.Pool pool, @Nullable Expr add, @Nullable Expr set,
                                  @Nullable Expr rate, @Nullable Boolean paused)
        {
            if (pool == null) return;
            if (set != null) pool.set(set.eval(ctx), ctx.now, ctx.tps);
            if (add != null) pool.add(add.eval(ctx), ctx.now, ctx.tps);
            if (rate != null) pool.setRate(rate.eval(ctx), ctx.now, ctx.tps);
            if (paused != null) pool.setPaused(paused, ctx.now, ctx.tps);
        }
    }
}
