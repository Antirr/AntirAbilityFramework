package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.expr.DepClass;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.builtin.ability7.runtime.OwnedApi;

import java.util.LinkedHashMap;
import java.util.Map;

/** Guards: ops that end their block when false (D3). No {@code When}/{@code Do} wrapper. */
public final class GuardOps
{
    private GuardOps() {}

    // ======================== If ========================
    /** {@code { "If": "Charge >= 3" }} — ends the block when false. */
    public static final class IfSpec implements OpSpec
    {
        public static final BuilderCodec<IfSpec> CODEC = BuilderCodec.builder(IfSpec.class, IfSpec::new)
            .append(new KeyedCodec<>("Test", Formula.CODEC), (s, v) -> s.test = v, s -> s.test).add()
            .build();

        Formula test;

        @Override
        public Op link(Linker l)
        {
            Expr e = l.expr(test, Expr.ONE);
            if (e.dep() == DepClass.TARGET) l.error("If reads a target; use Filter to keep some targets");
            if (e.isConst()) return e.constValue() != 0f ? ctx -> true : ctx -> false;
            return e::test;
        }
    }

    // ======================== Stop ========================
    /**
     * {@code { "Stop": true }}: the rest of the hook does not run, later blocks included; the cast goes
     * on. {@code { "Stop": "Found == 0" }} stops only when the formula holds, so a refusal with feedback
     * is one block ending in a conditional Stop.
     */
    public static final class StopSpec implements OpSpec
    {
        public static final BuilderCodec<StopSpec> CODEC = BuilderCodec.builder(StopSpec.class, StopSpec::new)
            .append(new KeyedCodec<>("When", Formula.CODEC), (s, v) -> s.when = v, s -> s.when).add()
            .build();

        Formula when;

        @Override
        public Op link(Linker l)
        {
            Expr e = l.expr(when, Expr.ONE);
            if (e.dep() == DepClass.TARGET) l.error("Stop reads a target; Filter the targets first");
            return ctx ->
            {
                if (!e.test(ctx)) return true;
                ctx.halted = true;
                return false;
            };
        }
    }

    // ======================== Filter ========================
    /** {@code { "Filter": "Hostile && Distance < 4" }} — keeps the targets for which it is true. */
    public static final class FilterSpec implements OpSpec
    {
        public static final BuilderCodec<FilterSpec> CODEC = BuilderCodec.builder(FilterSpec.class, FilterSpec::new)
            .append(new KeyedCodec<>("Test", Formula.CODEC), (s, v) -> s.test = v, s -> s.test).add()
            .build();

        Formula test;

        @Override
        public Op link(Linker l)
        {
            Expr e = l.expr(test, Expr.ONE);
            return ctx ->
            {
                ctx.filterTargets(e);
                return true;
            };
        }
    }

    // ======================== Chance ========================
    /** {@code { "Chance": 0.3 }} — continues with that probability; deterministic per tick and cast. */
    public static final class ChanceSpec implements OpSpec
    {
        public static final BuilderCodec<ChanceSpec> CODEC = BuilderCodec.builder(ChanceSpec.class, ChanceSpec::new)
            .append(new KeyedCodec<>("P", Formula.CODEC), (s, v) -> s.p = v, s -> s.p).add()
            .build();

        Formula p;

        @Override
        public Op link(Linker l)
        {
            Expr e = l.expr(p, Expr.ONE);
            return ctx -> ctx.random() < e.eval(ctx);
        }
    }

    // ======================== Cost ========================
    /**
     * {@code { "Cost": { "CursedEnergy": 15 } }}, {@code { "Cost": { "Owner.CursedEnergy": 2 } }}.
     * All or nothing. When it cannot pay: an owned entity ends with {@code Depleted}, a charging cast
     * ends with {@code ServerFail}, anything else just ends the block. {@code "Else": "Skip"} forces
     * the last.
     */
    public static final class CostSpec implements OpSpec
    {
        public static final BuilderCodec<CostSpec> CODEC = BuilderCodec.builder(CostSpec.class, CostSpec::new)
            .append(new KeyedCodec<>("Stats", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.stats = v, s -> s.stats).add()
            .append(new KeyedCodec<>("Else", Codec.STRING), (s, v) -> s.otherwise = v, s -> s.otherwise).add()
            .build();

        Map<String, Formula> stats = new LinkedHashMap<>();
        String otherwise;

        @Override
        public Op link(Linker l)
        {
            int n = stats.size();
            int[] index = new int[n];
            int[] subject = new int[n];
            Expr[] amount = new Expr[n];
            int i = 0;
            for (Map.Entry<String, Formula> e : stats.entrySet())
            {
                String name = e.getKey();
                int s = Symbol.S_SELF;
                if (name.startsWith("Owner."))
                {
                    s = Symbol.S_OWNER;
                    name = name.substring(6);
                }
                else if (name.startsWith("Self.")) name = name.substring(5);
                index[i] = l.statIndex(name);
                subject[i] = s;
                amount[i] = l.expr(e.getValue());
                i++;
            }
            boolean skip = "Skip".equalsIgnoreCase(otherwise);
            return new CostOp(index, subject, amount, skip);
        }
    }

    record CostOp(int[] index, int[] subject, Expr[] amount, boolean skip) implements Op
    {
        @Override
        public boolean run(EffectContext ctx)
        {
            for (int i = 0; i < index.length; i++)
            {
                Ref<EntityStore> payer = ctx.subject(subject[i]);
                if (ctx.stat(payer, index[i], false) < amount[i].eval(ctx)) return fail(ctx);
            }
            for (int i = 0; i < index.length; i++)
            {
                Ref<EntityStore> payer = ctx.subject(subject[i]);
                EntityStatMap stats = ctx.access.getComponent(payer, EntityStatMap.getComponentType());
                if (stats == null) continue;
                EntityStatValue v = stats.get(index[i]);
                if (v != null) stats.subtractStatValue(index[i], amount[i].eval(ctx));
            }
            return true;
        }

        private boolean fail(EffectContext ctx)
        {
            if (skip) return false;
            if (ctx.owned != null) OwnedApi.end(ctx.access, ctx.self, EndReason.Depleted);
            else if (ctx.castLane != null && ctx.castLane.phase == CastState.CHARGE)
                Casts.end(ctx.store, ctx.access, ctx.caster, ctx.lane, EndReason.ServerFail);
            return false;
        }
    }
}
