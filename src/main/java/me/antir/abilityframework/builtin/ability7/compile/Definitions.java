package me.antir.abilityframework.builtin.ability7.compile;

import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.asset.A7EntityAsset;
import me.antir.abilityframework.builtin.ability7.asset.A7ModifierAsset;
import me.antir.abilityframework.builtin.ability7.core.Ability7Config;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.expr.Builtins;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Compiled definitions, by asset index, built on first use and dropped wholesale on any reload
 * ({@link #invalidate}). Abilities are cached per {@code (ability, structural modifier set)}: most
 * entities share the base one, and stacks and levels never enter the key (D8).
 */
public final class Definitions
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final int MAX_ENTITY_DEPTH = 16;

    private final Map<AbilityKey, CompiledAbility> abilities = new ConcurrentHashMap<>();
    private final Map<Integer, CompiledEntity> entities = new ConcurrentHashMap<>();
    private final Map<Integer, CompiledModifier> modifiers = new ConcurrentHashMap<>();
    /** Problems per asset, kept for {@code /a7 errors}. */
    private final Map<String, List<String>> problems = new ConcurrentHashMap<>();
    private volatile int generation = 1;
    private final ThreadLocal<Integer> entityDepth = ThreadLocal.withInitial(() -> 0);

    private final Builtins builtins = new Builtins(new Builtins.Lookups()
    {
        @Override
        public int statIndex(String id)
        {
            int i = EntityStatType.getAssetMap().getIndex(id);
            return i == Integer.MIN_VALUE ? -1 : i;
        }

        @Override
        public int abilityIndex(String id)
        {
            int i = A7AbilityAsset.getAssetMap().getIndex(id);
            return i == Integer.MIN_VALUE ? -1 : i;
        }

        @Override
        public int effectIndex(String id)
        {
            int i = EntityEffect.getAssetMap().getIndex(id);
            return i == Integer.MIN_VALUE ? -1 : i;
        }

        @Override
        public int configSlot(String key) {
            return Ability7Config.slot(key);
        }

        @Override
        public int intern(String id) {
            return Symbols.intern(id);
        }

        @Nullable
        @Override
        public Builtins.TermResolver term(String prefix) {
            return Ability7.extensions().termResolver(prefix);
        }
    });

    public Builtins builtins() {
        return builtins;
    }

    public int generation() {
        return generation;
    }

    /** Any asset store or the config reloaded: every compiled thing is stale. */
    public synchronized void invalidate()
    {
        abilities.clear();
        entities.clear();
        modifiers.clear();
        problems.clear();
        generation++;
    }

    // ======================== ABILITIES ========================
    /**
     * The ability as resolved under {@code structural} (modifier indices, sorted; empty = base).
     * Null when the asset is missing or failed to compile at all.
     */
    @Nullable
    public CompiledAbility ability(int index, int[] structural)
    {
        AbilityKey cacheKey = new AbilityKey(index, structural);
        long key = ((long) index << 32) ^ structuralHash(structural);
        CompiledAbility cached = abilities.get(cacheKey);
        if (cached != null) return cached;
        A7AbilityAsset asset = A7AbilityAsset.getAssetMap().getAsset(index);
        if (asset == null || asset.isUnknown() || asset.isAbstract()) return null;

        List<A7ModifierAsset> mods = new ArrayList<>();
        for (int m : structural)
        {
            A7ModifierAsset ma = A7ModifierAsset.getAssetMap().getAsset(m);
            if (ma != null && !ma.isUnknown()) mods.add(ma);
        }
        List<String> errors = new ArrayList<>();
        CompiledAbility compiled;
        try
        {
            compiled = new AbilityCompiler(this, asset, index, mods, key, errors).compile();
        }
        catch (RuntimeException e)
        {
            errors.add(asset.getId() + ": compile crashed: " + e);
            LOGGER.atSevere().withCause(e).log("[ability7] %s failed to compile", asset.getId());
            compiled = null;
        }
        report("Ability " + asset.getId() + (structural.length > 0 ? " +" + structural.length + " mods" : ""), errors);
        if (compiled != null) abilities.put(new AbilityKey(index, structural.clone()), compiled);
        return compiled;
    }

    /** The cache's key: the ability and its exact structural set, so two sets can never share a compile. */
    private record AbilityKey(int index, int[] structural)
    {
        @Override
        public boolean equals(Object o) {
            return o instanceof AbilityKey k && k.index == index && Arrays.equals(k.structural, structural);
        }

        @Override
        public int hashCode() {
            return index * 31 + Arrays.hashCode(structural);
        }
    }

    @Nullable
    public CompiledAbility ability(String id)
    {
        int index = A7AbilityAsset.getAssetMap().getIndex(id);
        return index < 0 || index == Integer.MIN_VALUE ? null : ability(index, new int[0]);
    }

    /** The compiled ability's {@code structuralKey}: an identifier for logs and diffs, not the cache key. */
    private static long structuralHash(int[] mods)
    {
        long h = 0L;
        for (int m : mods) h = h * 0x100000001B3L + m + 1;
        return h & 0xFFFFFFFFL;
    }

    // ======================== ENTITIES ========================
    @Nullable
    public CompiledEntity entity(int index)
    {
        if (index < 0) return null;
        CompiledEntity cached = entities.get(index);
        if (cached != null) return cached;
        A7EntityAsset asset = A7EntityAsset.getAssetMap().getAsset(index);
        if (asset == null || asset.isUnknown() || asset.isAbstract()) return null;

        int depth = entityDepth.get();
        if (depth >= MAX_ENTITY_DEPTH) return null;
        entityDepth.set(depth + 1);
        List<String> errors = new ArrayList<>();
        CompiledEntity compiled;
        try
        {
            compiled = new EntityCompiler(this, asset, index, errors).compile();
        }
        catch (RuntimeException e)
        {
            errors.add(asset.getId() + ": compile crashed: " + e);
            LOGGER.atSevere().withCause(e).log("[ability7] entity %s failed to compile", asset.getId());
            compiled = null;
        }
        finally
        {
            entityDepth.set(depth);
        }
        report("Entity " + asset.getId(), errors);
        if (compiled != null) entities.put(index, compiled);
        return compiled;
    }

    // ======================== MODIFIERS ========================
    @Nullable
    public CompiledModifier modifier(int index)
    {
        if (index < 0) return null;
        CompiledModifier cached = modifiers.get(index);
        if (cached != null) return cached;
        A7ModifierAsset asset = A7ModifierAsset.getAssetMap().getAsset(index);
        if (asset == null || asset.isUnknown()) return null;
        List<String> errors = new ArrayList<>();
        CompiledModifier compiled = ModifierCompiler.compile(this, asset, index, errors);
        report("Modifier " + asset.getId(), errors);
        modifiers.put(index, compiled);
        return compiled;
    }

    /** Compiles everything once so a broken file shows up at load rather than at first cast. */
    public void compileAll()
    {
        for (A7AbilityAsset a : A7AbilityAsset.getAssetMap().getAssetMap().values())
        {
            int i = A7AbilityAsset.getAssetMap().getIndex(a.getId());
            if (i >= 0) ability(i, new int[0]);
        }
        for (A7EntityAsset e : A7EntityAsset.getAssetMap().getAssetMap().values())
        {
            int i = A7EntityAsset.getAssetMap().getIndex(e.getId());
            if (i >= 0) entity(i);
        }
        for (A7ModifierAsset m : A7ModifierAsset.getAssetMap().getAssetMap().values())
        {
            int i = A7ModifierAsset.getAssetMap().getIndex(m.getId());
            if (i >= 0) modifier(i);
        }
    }

    // ======================== PROBLEMS ========================
    private void report(String what, List<String> errors)
    {
        if (errors.isEmpty())
        {
            problems.remove(what);
            return;
        }
        problems.put(what, List.copyOf(errors));
        for (String e : errors) LOGGER.atWarning().log("[ability7] %s", e);
    }

    public Map<String, List<String>> problems() {
        return new TreeMap<>(problems);
    }
}
