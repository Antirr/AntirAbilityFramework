package me.antir.abilityframework.builtin.ability7.runtime;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.asset.A7ModifierAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledModifier;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.compile.Definitions;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.core.Ability7Config;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.ExprEnv;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;

import java.util.Arrays;
import java.util.Map;

/**
 * The split bake (D8). Per instance and only when dirty: evaluate base params at the level, fold the
 * modifiers' buckets, write {@code float[] params}, the enabled mask and the timing signatures. The
 * structural half (hooks, swaps) is a shared {@link CompiledAbility} looked up by structural set.
 *
 * <pre>
 * base'  = any Override ? ΣOverride : base
 * final  = (base' + ΣAdd) × (1 + ΣIncrease) × Π(1 + More)
 * </pre>
 */
public final class Bake
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final ThreadLocal<Env> ENV = ThreadLocal.withInitial(Env::new);

    private Bake() {}

    /** Bakes every dirty instance. Cheap when nothing is dirty. @return true when anything changed */
    public static boolean bake(AbilitySet set)
    {
        Definitions defs = Ability7.definitions();
        if (set.generation != defs.generation())
        {
            set.invalidateAll();
            set.generation = defs.generation();
        }
        if (!set.isDirty(AbilitySet.DIRTY_BAKE)) return false;

        for (int i = 0; i < set.modifierCount(); i++)
        {
            AbilitySet.Granted g = set.modifier(i);
            if (g.index < 0)
            {
                int idx = A7ModifierAsset.getAssetMap().getIndex(g.id);
                g.index = idx == Integer.MIN_VALUE ? -2 : idx;
            }
        }

        Env env = ENV.get();
        env.set = set;
        for (int i = 0; i < set.count(); i++)
        {
            AbilitySet.Instance inst = set.get(i);
            if (inst.dirty) bakeInstance(defs, set, inst, env);
        }
        env.set = null;
        set.clearDirty(AbilitySet.DIRTY_BAKE);
        set.markDirty(AbilitySet.DIRTY_BIND);
        return true;
    }

    private static void bakeInstance(Definitions defs, AbilitySet set, AbilitySet.Instance inst, Env env)
    {
        inst.dirty = false;
        inst.wakeUpkeep();
        int index = A7AbilityAsset.getAssetMap().getIndex(inst.id);
        if (index < 0 || index == Integer.MIN_VALUE)
        {
            if (inst.resolved != null || inst.abilityIndex != -2) LOGGER.atWarning().log("[ability7] granted ability '%s' does not exist", inst.id);
            inst.resolved = null;
            inst.abilityIndex = -2;
            return;
        }
        inst.abilityIndex = index;
        CompiledAbility base = defs.ability(index, new int[0]);
        if (base == null)
        {
            inst.resolved = null;
            return;
        }

        // ---- structural resolve (shared) ----
        IntArrayList structural = new IntArrayList();
        for (int m = 0; m < set.modifierCount(); m++)
        {
            CompiledModifier cm = defs.modifier(set.modifier(m).index);
            if (cm != null && cm.structural && cm.reaches(index, base.labelMask)) structural.add(cm.index);
        }
        int[] key = structural.toIntArray();
        Arrays.sort(key);
        CompiledAbility prev = inst.resolved;
        CompiledAbility ab = key.length == 0 ? base : defs.ability(index, key);
        if (ab == null) ab = base;
        inst.resolved = ab;
        inst.level = Math.max(1, Math.min(inst.level, ab.maxLevel));

        // ---- params ----
        int n = ab.paramBase.length;
        float[] params = inst.params.length == n ? inst.params : new float[n];
        env.level = inst.level;
        env.params = params;
        env.stacks = 0;
        for (int p = 0; p < n; p++) params[p] = ab.paramBase[p].eval(env);
        fold(defs, set, ab, params, env);
        inst.params = params;

        // ---- vars: carried by name across layouts ----
        if (prev != ab || inst.vars.length != ab.varInitial.length)
        {
            float[] vars = ab.varInitial.clone();
            Map<String, Float> saved = inst.takeSavedVars();
            for (int v = 0; v < ab.varNames.length; v++)
            {
                String name = ab.varNames[v];
                if (saved != null && saved.containsKey(name)) vars[v] = saved.get(name);
                else if (prev != null)
                {
                    int old = prev.varSlots.getOrDefault(name, -1);
                    if (old >= 0 && old < inst.vars.length) vars[v] = inst.vars[old];
                }
            }
            inst.vars = vars;
            inst.varTouched = new long[vars.length];
        }

        // ---- per move ----
        int moves = ab.moves.length;
        if (inst.readyTick.length != moves)
        {
            inst.readyTick = Arrays.copyOf(inst.readyTick, moves);
            inst.poolNextTick = Arrays.copyOf(inst.poolNextTick, moves);
            inst.activatedTick = Arrays.copyOf(inst.activatedTick, moves);
            inst.chainLast = Arrays.copyOf(inst.chainLast, moves * AbilitySet.Instance.CHAIN_BRACKETS);
            inst.chainTick = Arrays.copyOf(inst.chainTick, moves * AbilitySet.Instance.CHAIN_BRACKETS);
            inst.poolLocked = Arrays.copyOf(inst.poolLocked, moves);
            inst.poolTrickle = Arrays.copyOf(inst.poolTrickle, moves);
        }
        // Pool sizes per level; a new move starts full, and a level-up that grows a pool tops it up by the growth.
        int[] max = new int[moves];
        for (int m = 0; m < moves; m++)
        {
            CompiledMove move = ab.moves[m];
            max[m] = move.chargesExpr != null ? Math.max(1, Math.round(move.chargesExpr.eval(env))) : 0;
        }
        if (inst.poolCharges.length != moves || !Arrays.equals(inst.poolMax, max))
        {
            int[] charges = Arrays.copyOf(inst.poolCharges, moves);
            for (int m = 0; m < moves; m++)
            {
                int before = m < inst.poolMax.length ? inst.poolMax[m] : -1;
                if (before < 0 || m >= inst.poolCharges.length) charges[m] = max[m];
                else charges[m] = Math.max(0, Math.min(max[m], charges[m] + Math.max(0, max[m] - before)));
            }
            inst.poolCharges = charges;
            inst.poolMax = max;
        }
        env.slowScale = chargeSlowScale(ab, params);
        long mask = 0L;
        int[] sig = new int[moves];
        for (int m = 0; m < moves; m++)
        {
            CompiledMove move = ab.moves[m];
            if (move.enabledByDefault) mask |= 1L << m;
            sig[m] = timingSignature(move, env);
        }
        inst.moveEnabledMask = mask;
        inst.timingSignature = sig;
        if (inst.refs.length != ab.refSlots.size()) inst.refs = Arrays.copyOf(inst.refs, ab.refSlots.size());
        if (inst.banks.length != ab.bankCount) inst.banks = new float[ab.bankCount];
        env.params = null;
    }

    private static void fold(Definitions defs, AbilitySet set, CompiledAbility ab, float[] params, Env env)
    {
        int n = params.length;
        if (set.modifierCount() == 0 || n == 0) return;
        float[] override = env.scratch(0, n), add = env.scratch(1, n), inc = env.scratch(2, n), more = env.scratch(3, n);
        boolean[] overridden = env.flags(n);
        boolean any = false;
        for (int m = 0; m < set.modifierCount(); m++)
        {
            AbilitySet.Granted g = set.modifier(m);
            CompiledModifier cm = defs.modifier(g.index);
            if (cm == null || !cm.reaches(ab.index, ab.labelMask)) continue;
            env.stacks = Math.min(g.stacks, cm.maxStacks);
            for (CompiledModifier.Fold f : cm.folds)
            {
                float v = Float.NaN;
                for (int p = 0; p < n; p++)
                {
                    if (!cm.foldHits(f.param(), ab.paramNames[p])) continue;
                    if (Float.isNaN(v)) v = f.value().eval(env);
                    any = true;
                    switch (f.bucket())
                    {
                        case CompiledModifier.OVERRIDE ->
                        {
                            override[p] += v;
                            overridden[p] = true;
                        }
                        case CompiledModifier.ADD -> add[p] += v;
                        case CompiledModifier.INCREASE -> inc[p] += v;
                        default -> more[p] = (more[p] == 0f ? 1f : more[p]) * (1f + v);
                    }
                }
            }
        }
        if (!any) return;
        for (int p = 0; p < n; p++)
        {
            float base = overridden[p] ? override[p] : params[p];
            float m = more[p] == 0f ? 1f : more[p];
            params[p] = (base + add[p]) * (1f + inc[p]) * m;
        }
    }

    /**
     * What decides the shape of a move's generated chain: stage times (ticks), stage speeds (hundredths),
     * MinStages and Hang. Equal signatures share a shell.
     */
    static int timingSignature(CompiledMove move, ExprEnv env)
    {
        int h = move.hang ? 1 : 2;
        h = h * 31 + Math.round(move.minStages.eval(env));
        float slowScale = env instanceof Env e ? e.chargeSlowScale() : 1f;
        for (CompiledMove.Stage r : move.stages)
        {
            h = h * 31 + Math.round(r.time().eval(env) * 30f);
            h = h * 31 + Math.round(stageSpeed(r.moveSpeed().eval(env), slowScale) * 100f);
        }
        return h;
    }

    /** An ability's base params at a level, with no modifiers and no caster (for pre-generating chains). */
    public static float[] paramsAt(CompiledAbility ab, int level)
    {
        Env env = new Env();
        env.level = level;
        float[] params = new float[ab.paramBase.length];
        env.params = params;
        for (int p = 0; p < params.length; p++) params[p] = ab.paramBase[p].eval(env);
        return params;
    }

    /** An environment that reads {@code params} at {@code level}: enough for anything known at bake. */
    public static ExprEnv envAt(float[] params, int level)
    {
        Env env = new Env();
        env.params = params;
        env.level = level;
        return env;
    }

    /** The instance's ChargeSlowScale param (always present; default 1). */
    public static float chargeSlowScale(CompiledAbility ab, float[] params)
    {
        int slot = ab.paramSlots.getOrDefault("ChargeSlowScale", -1);
        return slot >= 0 && slot < params.length ? params[slot] : 1f;
    }

    /** {@code speed = 1 - (1 - MoveSpeed) × ChargeSlowScale}. */
    public static float stageSpeed(float moveSpeed, float chargeSlowScale) {
        return Math.max(0f, 1f - (1f - moveSpeed) * chargeSlowScale);
    }

    /** The bake's expression environment: Level, earlier params, Config, Level(X), Stacks. */
    static final class Env implements ExprEnv
    {
        private final float[] stack = new float[Expr.STACK_SIZE];
        private float[][] scratch = new float[4][16];
        private boolean[] flags = new boolean[16];
        AbilitySet set;
        float[] params;
        int level = 1;
        int stacks;

        float slowScale = 1f;

        float chargeSlowScale() {
            return slowScale;
        }

        float[] scratch(int which, int n)
        {
            if (scratch[which].length < n) scratch[which] = new float[n];
            Arrays.fill(scratch[which], 0, n, 0f);
            return scratch[which];
        }

        boolean[] flags(int n)
        {
            if (flags.length < n) flags = new boolean[n];
            Arrays.fill(flags, 0, n, false);
            return flags;
        }

        @Override
        public float load(Symbol s)
        {
            switch (s.kind())
            {
                case Symbol.K_PARAM: return params != null && s.index() < params.length ? params[s.index()] : 0f;
                case Symbol.K_LEVEL: return level;
                case Symbol.K_CONFIG: return Ability7Config.value(s.index());
                case Symbol.K_STACKS: return stacks;
                case Symbol.K_LEVEL_OF:
                {
                    if (set == null) return 0f;
                    int slot = set.slotOf(s.index());
                    return slot >= 0 ? set.get(slot).level : 0f;
                }
                default: return 0f;
            }
        }

        @Override
        public float[] stack() {
            return stack;
        }
    }

}
