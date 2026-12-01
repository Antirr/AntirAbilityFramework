package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.Seals;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;

import javax.annotation.Nullable;

/**
 * Sealing: a caster's own abilities refused by label while a stance stands (an anti-domain seals the techniques,
 * a ward everything but itself). The ability that placed the seal is spared, so its own Lower still works.
 *
 * <pre>
 * { "Seal": { "Source": "AntiDomain", "Only": ["Card", "Combat", "Support"] } }    everything else is refused
 * { "Seal": { "Source": "Gag", "Labels": ["Technique"], "Seconds": 4, "To": "Targets" } }
 * { "Unseal": "AntiDomain" }
 * </pre>
 */
public final class SealOps
{
    private SealOps() {}

    static void register(AbilityExtensions ext)
    {
        ext.op("Seal", SealSpec.CODEC, null);
        ext.op("Unseal", UnsealSpec.CODEC, "Source");
    }

    private static void each(EffectContext ctx, boolean targets, java.util.function.Consumer<Ref<EntityStore>> body)
    {
        if (!targets)
        {
            if (ctx.caster != null && ctx.caster.isValid()) body.accept(ctx.caster);
            return;
        }
        for (int i = 0; i < ctx.targetCount(); i++)
        {
            Ref<EntityStore> t = ctx.targetAt(i);
            if (t != null && t.isValid()) body.accept(t);
        }
    }

    private static boolean targets(Linker l, @Nullable String to)
    {
        if (to == null || "Caster".equals(to) || "Self".equals(to) || "Owner".equals(to)) return false;
        if ("Targets".equals(to)) return true;
        l.error("To is Caster (default) or Targets");
        return false;
    }

    /** The binder re-reads the keys, so a sealed move greys out (and comes back) at once. */
    private static void rebind(EffectContext ctx, Ref<EntityStore> who)
    {
        AbilitySet set = ctx.access.getComponent(who, Ability7.abilitySetType());
        if (set != null) set.markDirty(AbilitySet.DIRTY_BIND);
    }

    // ======================== Seal ========================
    public static final class SealSpec implements OpSpec
    {
        public static final BuilderCodec<SealSpec> CODEC = BuilderCodec.builder(SealSpec.class, SealSpec::new)
            .append(new KeyedCodec<>("Source", Codec.STRING), (s, v) -> s.source = v, s -> s.source).add()
            .append(new KeyedCodec<>("Only", Codec.STRING_ARRAY), (s, v) -> s.only = v, s -> s.only).add()
            .append(new KeyedCodec<>("Labels", Codec.STRING_ARRAY), (s, v) -> s.labels = v, s -> s.labels).add()
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String source = "Seal", to;
        String[] only, labels;
        Formula seconds;

        @Override
        public Op link(Linker l)
        {
            if ((only == null) == (labels == null)) l.error("Seal takes one of Only (what may still cast) or Labels (what may not)");
            boolean permit = only != null;
            long mask = Symbols.exactMask(permit ? only : labels != null ? labels : new String[0]);
            int src = Symbols.intern(source);
            Expr secs = l.optionalExpr(seconds);
            boolean toTargets = targets(l, to);
            return ctx ->
            {
                if (!(ctx.access instanceof CommandBuffer<EntityStore> cb)) return true;
                long until = secs != null ? ctx.now + Math.max(1L, ctx.ticks(secs.eval(ctx))) : Long.MAX_VALUE;
                int spare = ctx.ability != null ? ctx.ability.index : -1;
                each(ctx, toTargets, who ->
                {
                    Seals seals = cb.getComponent(who, Ability7.sealsType());
                    if (seals == null)
                    {
                        seals = new Seals();
                        cb.addComponent(who, Ability7.sealsType(), seals);
                    }
                    seals.set(src, mask, permit, until, spare);
                    rebind(ctx, who);
                });
                return true;
            };
        }
    }

    // ======================== Unseal ========================
    public static final class UnsealSpec implements OpSpec
    {
        public static final BuilderCodec<UnsealSpec> CODEC = BuilderCodec.builder(UnsealSpec.class, UnsealSpec::new)
            .append(new KeyedCodec<>("Source", Codec.STRING), (s, v) -> s.source = v, s -> s.source).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String source = "Seal", to;

        @Override
        public Op link(Linker l)
        {
            int src = Symbols.intern(source);
            boolean toTargets = targets(l, to);
            return ctx ->
            {
                each(ctx, toTargets, who ->
                {
                    Seals seals = ctx.access.getComponent(who, Ability7.sealsType());
                    if (seals != null && seals.clear(src)) rebind(ctx, who);
                });
                return true;
            };
        }
    }
}
