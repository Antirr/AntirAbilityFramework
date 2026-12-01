package me.antir.abilityframework.builtin.ability.data.registry;

import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability.data.cast.Gestures;
import me.antir.abilityframework.builtin.ability.data.program.AbilityMoveCompiler;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityAsset;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityMod;
import me.antir.abilityframework.builtin.ability.data.mod.ModSet;
import me.antir.abilityframework.builtin.ability.data.mod.ModStack;
import org.bson.BsonDocument;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Compiled abilities as modified: one real {@link ProgramRegistry.Compiled} per distinct (ability, mod
 * set), shared by every entity holding that set. Compiling keeps per-instruction checks out of the
 * runner and lets mods add moves; the cost is paid once per combination, not per entity.
 *
 * <ul>
 * <li>Only an asset reload invalidates entries ({@link ProgramRegistry#generation()} is compared on
 *     every read), since variants bake interned indices. Granting or revoking mods just changes which
 *     entry an entity resolves to.</li>
 * <li>A patch that fails to compile caches the base under its key, so it is logged once and never
 *     retried.</li>
 * </ul>
 */
public final class VariantRegistry
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /**
     * Ceiling, not an eviction policy: hitting it means content mints combinations instead of reusing
     * them, and the rebuild makes that visible in the log.
     */
    public static final int MAX_VARIANTS = 8192;

    /** Guards compilation only; reads are lock-free. Stops two world threads compiling one key twice. */
    private static final Object COMPILE_LOCK = new Object();

    private static final Map<ModSet, ProgramRegistry.Compiled> VARIANTS = new ConcurrentHashMap<>();

    /** Starts stale so the first resolve rebuilds. */
    private static volatile int generation = -1;

    /** Ability index to the gesture tracks its mods bind, filled by the warm pass. */
    private static volatile int[] gestureMask = new int[0];

    private VariantRegistry() {}

    // ======================== INSTALLING ========================
    /**
     * Called by {@code AbilityCompiler.compileAll} after the base abilities compile and before any mod
     * warms. Source documents come from {@link DefinitionsRegistry}, with {@code Parent} applied.
     */
    public static void onAbilitiesCompiled()
    {
        gestureMask = new int[0];
        VARIANTS.clear();
    }

    // ======================== RESOLVING ========================
    /**
     * Returns {@code base} for an empty mod set.
     *
     * @param mods {@code ModRegistry.reaching} order, filtered, each entry {@link ModStack}-packed with
     *             its stacks. Never re-sorted here: the order is what makes entities share an entry.
     */
    public static ProgramRegistry.Compiled variantOf(ProgramRegistry.Compiled base, int[] mods)
    {
        if (base == null || mods == null || mods.length == 0) return base;

        int epoch = ProgramRegistry.generation();
        if (epoch != generation)
        {
            synchronized (COMPILE_LOCK)
            {
                if (epoch != generation)
                {
                    VARIANTS.clear();
                    generation = epoch;
                }
            }
        }

        ModSet key = new ModSet(base.abilityIndex(), mods);
        ProgramRegistry.Compiled cached = VARIANTS.get(key);
        if (cached != null) return cached;

        synchronized (COMPILE_LOCK)
        {
            cached = VARIANTS.get(key);
            if (cached != null) return cached;

            if (VARIANTS.size() >= MAX_VARIANTS)
            {
                LOGGER.atWarning().log("ability mods: %d compiled variants is more than the table holds;"
                    + " rebuilding it. Content is minting combinations rather than reusing them",
                    VARIANTS.size());
                VARIANTS.clear();
            }

            ProgramRegistry.Compiled built = build(base, mods);
            VARIANTS.put(key, built);
            return built;
        }
    }

    /**
     * Merges the patches over the ability's document with {@link Bson#merge} (same rules as
     * {@code "Parent"} inheritance) and compiles the result. The merge keeps existing key positions and
     * appends new ones, so base moves keep their indices and persisted {@code unlockedMoves} bits stay valid.
     */
    private static ProgramRegistry.Compiled build(ProgramRegistry.Compiled base, int[] mods)
    {
        AbilityAsset source = DefinitionsRegistry.ABILITIES.definitionOf(base.abilityId());
        if (source == null)
        {
            LOGGER.atWarning().log("ability mods: '%s' has no recorded source document, so it cannot be"
                + " modified; casting it unmodified", base.abilityId());
            return base;
        }

        // Copied: if every mod is missing nothing merges, and the removes below would edit the asset
        // store's own document.
        BsonDocument unpatched = Bson.copy(source.getBody()).asDocument();
        // Stripped here too so the "changed nothing" compare below is like for like.
        unpatched.remove("Abstract");
        unpatched.remove("Parent");

        BsonDocument body = unpatched;
        for (int packed : mods)
        {
            AbilityMod mod = ModRegistry.at(ModStack.index(packed));
            if (mod == null) continue;

            // Stacks are already capped on the way in, so the patch expands at exactly the key's count.
            body = Bson.merge(body, mod.patch(ModStack.stacks(packed)));
        }

        // A patched "Abstract" would compile the ability to nothing; it is a file-level key.
        body.remove("Abstract");
        body.remove("Parent");

        // Unchanged merge stays on the base. Capacity-only mods carry a required but inert Patch.
        if (body.equals(unpatched)) return base;

        AbilityAsset merged = new AbilityAsset();
        merged.setId(base.abilityId());
        merged.setBody(body);

        List<String> errors = new ArrayList<>();
        ProgramRegistry.Compiled compiled = AbilityMoveCompiler.compile(merged, errors);
        if (!errors.isEmpty())
        {
            String applied = describe(mods);
            for (String error : errors)
                LOGGER.atWarning().log("ability '%s' with %s: %s", base.abilityId(), applied, error);
        }
        if (compiled == null)
        {
            LOGGER.atWarning().log("ability '%s' with %s compiled to nothing; casting it unmodified",
                base.abilityId(), describe(mods));
            return base;
        }
        return compiled;
    }

    // ======================== WARMING ========================
    /**
     * Compiles each mod that declares load-time state (a gesture {@code Interaction}, an experience
     * moment) against every ability it reaches, inside the load window between the base compile and the
     * table installs. A variant first built on a cast would declare into tables already published.
     *
     * <ul>
     * <li>Only single-mod variants are warmed; their union covers every combination, except two patches
     *     that only jointly form a declaration (unsupported).</li>
     * <li>Every stack count is warmed, since variants are keyed by count.</li>
     * </ul>
     *
     * @param out every variant built, so the caller can harvest what they declare
     */
    public static void warm(List<AbilityMod> mods, List<ProgramRegistry.Compiled> abilities,
                            List<ProgramRegistry.Compiled> out)
    {
        int widest = 0;
        for (ProgramRegistry.Compiled ability : abilities)
            widest = Math.max(widest, ability.abilityIndex());

        int[] gestures = new int[abilities.isEmpty() ? 0 : widest + 1];
        for (AbilityMod mod : mods)
        {
            if (!mod.declaresLoadTimeState()) continue;

            for (ProgramRegistry.Compiled ability : abilities)
            {
                if (!mod.targets().reaches(ability)) continue;

                for (int stacks = 1; stacks <= mod.maxStacks(); stacks++)
                {
                    int[] single = { ModStack.pack(mod.index(), stacks) };
                    ProgramRegistry.Compiled variant = build(ability, single);
                    if (variant == ability) continue;

                    VARIANTS.put(new ModSet(ability.abilityIndex(), single), variant);
                    out.add(variant);

                    int index = ability.abilityIndex();
                    if (index >= 0 && index < gestures.length)
                        gestures[index] |= Gestures.armedBy(variant.binds());
                }
            }
        }
        gestureMask = gestures;
    }

    /** Adopts the epoch the load is about to publish, so the first resolve keeps the warmed variants. */
    public static void sealWarm() {
        generation = ProgramRegistry.generation();
    }

    /**
     * Every gesture track any reaching mod could arm on an ability. Gestures are watched off bar
     * ability ids, not variants, so this is a conservative union: arming an unused track is cheap,
     * missing one makes a mod's move unreachable.
     */
    public static int moddedGestureMask(int abilityIndex)
    {
        int[] table = gestureMask;
        return abilityIndex >= 0 && abilityIndex < table.length ? table[abilityIndex] : 0;
    }

    // ======================== INSPECTION ========================
    public static int size() {
        return VARIANTS.size();
    }

    private static String describe(int[] mods)
    {
        StringBuilder out = new StringBuilder("mods [");
        for (int i = 0; i < mods.length; i++)
        {
            if (i > 0) out.append(", ");

            int index = ModStack.index(mods[i]);
            String name = ModRegistry.name(index);
            out.append(name != null ? name : String.valueOf(index));

            int stacks = ModStack.stacks(mods[i]);
            if (stacks > 1) out.append(" x").append(stacks);
        }
        return out.append(']').toString();
    }
}
