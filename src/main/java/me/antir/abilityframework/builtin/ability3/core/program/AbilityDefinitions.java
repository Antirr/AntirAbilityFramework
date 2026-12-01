package me.antir.abilityframework.builtin.ability3.core.program;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.data.asset.ModifierAsset;
import me.antir.abilityframework.builtin.ability3.data.modifier.ModifierMutator;
import me.antir.abilityframework.builtin.ability3.data.modifier.ModifierSet;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * The compiled definition table. Hot reload recompiles and swaps the whole table
 * (design doc 6.1); per-entity state survives because it is keyed by stable string ids.
 */
public final class AbilityDefinitions
{
    private static final HytaleLogger logger = HytaleLogger.forEnclosingClass();
    private static final Map<String, AbilityAsset> knownAssets = new ConcurrentHashMap<>();
    private static volatile Map<String, AbilityProgram> programs = Map.of();
    private static volatile int generation;
    // Compiles are deferred until the first ability-asset load: code abilities register
    // during plugin setup, before sounds/stats/calculators exist, and an early compile
    // would only log spurious link errors that the on-load recompile heals.
    private static volatile boolean assetsLoaded;
    // Modifier variants (design doc 4.5): keyed (abilityId | sorted applicable modifier
    // ids), shared by every entity with the same talent set; cleared on recompile.
    private static final Map<String, AbilityProgram> variants = new ConcurrentHashMap<>();

    /** Bumped on every recompile; cached derivations (trigger masks) key off it. */
    public static int generation() {
        return generation;
    }

    private AbilityDefinitions() {}

    public static void onAssetsLoaded(Map<String, AbilityAsset> loaded)
    {
        for (Map.Entry<String, AbilityAsset> entry : loaded.entrySet()) knownAssets.put(entry.getKey(), entry.getValue());
        assetsLoaded = true;
        recompileAll();
    }

    /**
     * Registers a code-defined ability (see {@link AbilityAsset#code}). It joins the
     * same definition table as JSON abilities and survives asset hot reloads.
     */
    public static void registerCodeAbility(AbilityAsset asset)
    {
        if (asset.getId() == null || asset.getId().isEmpty()) throw new IllegalArgumentException("code ability needs an id (use AbilityAsset.code(id))");
        // Subclass define* hooks run once here, before the first compile (no-op for fluent/JSON assets).
        asset.assembleCodeAbility();
        knownAssets.put(asset.getId(), asset);
        recompileAll();
    }

    public static void removeCodeAbility(String abilityId)
    {
        if (knownAssets.remove(abilityId) != null) recompileAll();
    }

    /** Full recompile — cheap at definition scale, and curves may affect everything. */
    public static synchronized void recompileAll()
    {
        if (!assetsLoaded) return;
        Map<String, AbilityProgram> next = new HashMap<>();
        int failed = 0;
        for (AbilityAsset asset : knownAssets.values())
        {
            // Abstract templates exist only to be Parents; they never compile, so they
            // can't be learned, cast, or listed.
            if (asset.isAbstract()) continue;

            List<String> errors = new ArrayList<>();
            AbilityProgram program = AbilityCompiler.compile(asset, errors);
            if (program != null) next.put(program.id, program);
            else
            {
                failed++;
                for (String error : errors)
                    logger.at(Level.SEVERE).log("ability link error: %s", error);
            }
        }
        programs = next;
        variants.clear();
        generation++;
        logger.at(Level.INFO).log("compiled %d ability program(s)%s", next.size(), failed > 0 ? " (" + failed + " failed)" : "");
    }

    public static AbilityProgram get(String abilityId) {
        return programs.get(abilityId);
    }

    /**
     * The RAW decoded asset for an id (not the compiled program) — including Abstract
     * templates, which never compile. Lets a runtime system read subclass-specific fields
     * (e.g. an {@code SAOProficiencyAsset}'s level rewards) by ability id.
     */
    public static AbilityAsset getAsset(String abilityId) {
        return knownAssets.get(abilityId);
    }

    /**
     * The program an entity actually runs: the base, or its modifier variant when the entity's
     * learned modifiers target this ability. A LEARNED ability hits the slot table's resolved-program
     * cache (one array index); anything else resolves its variant directly off the modifier ledger,
     * and the global variant cache only does work on the first use per talent set.
     *
     * <p>Both halves fold in absence — an entity carrying none of the ability components at all
     * reads the base program.
     */
    public static AbilityProgram programFor(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilityProgram learned = AbilityBooks.programOf(access, ref, abilityId, generation);
        return learned != null ? learned : variantFor(AbilityBooks.modifiers(access, ref), abilityId);
    }

    /**
     * Resolves the modifier variant WITHOUT consulting any per-slot cache (the caches themselves
     * build through this). Callers outside the book want {@link #programFor}.
     *
     * <p>Takes the {@link ModifierLedger} rather than a book because that is all it has ever read:
     * which modifiers are granted, which are switched on, which are scoped. A null ledger — an
     * entity with no grants at all — resolves to the base program.
     */
    public static AbilityProgram variantFor(ModifierLedger ledger, String abilityId)
    {
        AbilityProgram base = get(abilityId);
        if (base == null || ledger == null) return base;
        String[] modifierIds = ledger.modifiers();
        if (modifierIds.length == 0) return base;
        String[] scopedIds = ledger.modifiersScopedTo(abilityId);
        AbilityAsset asset = knownAssets.get(abilityId);
        if (asset == null) return base;
        java.util.List<ModifierAsset> applicable = new ArrayList<>(2);
        java.util.List<String> applicableIds = new ArrayList<>(2);
        for (String modifierId : modifierIds)
        {
            // Switched-off grants drop out of the applicable set — and therefore out of the
            // cache key — so a toggle lands on the correct (possibly cached) variant.
            if (!ledger.isModifierEnabled(modifierId)) continue;
            // Scoped-only grants ("ability:<id>" sources) never apply through Target
            // matching — they join below, and only on their scoped ability.
            if (ledger.isModifierScopedOnly(modifierId)) continue;

            ModifierAsset modifier = ModifierAsset.getAssetMap() != null ? ModifierAsset.getAssetMap().getAsset(modifierId) : null;
            // Barrier-only talents (no Modify/Mutate) are applied at spawn by the
            // BarrierComposeEvent listener, not here — leaving them out keeps the variant
            // cache from spawning an identical clone (and its key from fragmenting).
            if (modifier != null && modifier.appliesTo(asset) && modifier.hasProgramEdits())
            {
                applicable.add(modifier);
                applicableIds.add(modifierId);
            }
        }
        // Grants scoped to THIS ability: the scope is the targeting decision, so no
        // Target match — asset resolution, the enabled toggle, and the has-edits filter
        // still apply.
        for (String scopedId : scopedIds)
        {
            if (containsIgnoreCase(applicableIds, scopedId)) continue;
            if (!ledger.isModifierEnabled(scopedId)) continue;

            ModifierAsset modifier = ModifierAsset.getAssetMap() != null ? ModifierAsset.getAssetMap().getAsset(scopedId) : null;
            if (modifier != null && modifier.hasProgramEdits())
            {
                applicable.add(modifier);
                applicableIds.add(scopedId);
            }
        }
        if (applicable.isEmpty()) return base;
        applicableIds.sort(String::compareTo);
        String key = abilityId + "|" + String.join("+", applicableIds);
        AbilityProgram variant = variants.get(key);
        if (variant != null) return variant;
        synchronized (AbilityDefinitions.class)
        {
            variant = variants.get(key);
            if (variant != null) return variant;
            List<String> errors = new ArrayList<>();
            AbilityAsset clone = asset.cloneViaCodec();
            // Structural mutations (Mutate) rewrite the clone's action lists before the
            // numeric pass; a bad address fails the whole variant like a link error.
            ModifierMutator.apply(clone, applicable, errors);
            AbilityProgram compiled = errors.isEmpty() ? AbilityCompiler.compile(clone, errors, ModifierSet.of(applicable)) : null;
            if (compiled == null)
            {
                for (String error : errors)
                    logger.at(Level.SEVERE).log("modifier variant link error: %s", error);
                compiled = base;
            }
            variants.put(key, compiled);
            return compiled;
        }
    }

    public static Collection<String> ids() {
        return programs.keySet();
    }

    private static boolean containsIgnoreCase(List<String> ids, String id)
    {
        for (String candidate : ids)
            if (candidate.equalsIgnoreCase(id)) return true;

        return false;
    }
}
