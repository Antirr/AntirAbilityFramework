package me.antir.abilityframework.builtin.ability.data.constructEntity.area;

import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.Collection;

/**
 * The published table of compiled areas, indexed by interned area id.
 *
 * <ul>
 * <li>Installed wholesale on reload: readers see the whole old table or the whole new one.</li>
 * <li>A live {@link me.antir.abilityframework.builtin.ability.components.constructEntities.Area} holds its
 *     definition by id and re-resolves here, so hot reloads reach standing domes.</li>
 * <li>{@link #NAMES} is never cleared: ids are persisted with constructs, and renumbering would give a
 *     restored dome another file's hooks.</li>
 * <li>Inline areas intern as {@code "Construct/<id>"}; standalone files under their file name.</li>
 * </ul>
 */
public final class AreaDefs
{
    private static final AreaDefinition[] EMPTY = new AreaDefinition[0];

    public static final Names NAMES = new Names("area", 1 << 12);

    /** Sparse: a name with no definition has a null here. */
    private static volatile AreaDefinition[] byId = EMPTY;

    static
    {
        // Index 0 is "no area", so an unstamped component can never read as one.
        NAMES.intern("");
    }

    private AreaDefs() {}

    /** Mints on first sight. Compile and command time. */
    public static int id(String name) {
        return NAMES.intern(name);
    }

    @Nullable
    public static String nameOf(int id) {
        return NAMES.name(id);
    }

    @Nullable
    public static AreaDefinition byId(int id)
    {
        AreaDefinition[] snapshot = byId;
        return id > 0 && id < snapshot.length ? snapshot[id] : null;
    }

    /**
     * Areas declared inline at an ability's {@code Area} verb. Kept apart from the construct-owned set
     * and re-applied on each {@link #install}, because constructs and abilities load in either order.
     */
    private static final java.util.Map<Integer, AreaDefinition> INLINE = new java.util.concurrent.ConcurrentHashMap<>();

    /** Publishes an area written inline at a verb (by id, so an aura restored from disk can resolve it). */
    public static void register(@Nullable AreaDefinition def)
    {
        if (def == null || def.id() <= 0) return;
        INLINE.put(def.id(), def);
        apply(def);
    }

    /** Replaces the construct-owned half of the table. Load time only. Sized to the intern table. */
    public static void install(Collection<AreaDefinition> defs)
    {
        AreaDefinition[] table = new AreaDefinition[Math.max(NAMES.size(), 1)];
        for (AreaDefinition def : defs)
        {
            if (def == null) continue;
            if (def.id() > 0 && def.id() < table.length) table[def.id()] = def;
        }
        for (AreaDefinition def : INLINE.values())
        {
            if (def.id() > 0 && def.id() < table.length) table[def.id()] = def;
        }
        byId = table;
    }

    private static synchronized void apply(AreaDefinition def)
    {
        AreaDefinition[] table = byId;
        if (def.id() >= table.length)
        {
            table = java.util.Arrays.copyOf(table, Math.max(NAMES.size(), def.id() + 1));
        }
        table[def.id()] = def;
        byId = table;
    }
}
