package me.antir.abilityframework.builtin.ability.data.constructEntity.structure;

import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.Collection;

/**
 * The published table of compiled structures, indexed by interned id. Same model as {@code AreaDefs}:
 * installed wholesale, ids never renumbered (live domes hold them).
 */
public final class StructureDefs
{
    private static final StructureDefinition[] EMPTY = new StructureDefinition[0];

    public static final Names NAMES = new Names("structure", 1 << 12);

    private static volatile StructureDefinition[] byId = EMPTY;

    static
    {
        // Index 0 is "no structure", so an unstamped component can never read as one.
        NAMES.intern("");
    }

    private StructureDefs() {}

    public static int id(String name) {
        return NAMES.intern(name);
    }

    @Nullable
    public static String nameOf(int id) {
        return NAMES.name(id);
    }

    @Nullable
    public static StructureDefinition byId(int id)
    {
        StructureDefinition[] snapshot = byId;
        return id > 0 && id < snapshot.length ? snapshot[id] : null;
    }

    /**
     * Structures published one at a time (ability7 entities compile lazily, each on first use), kept apart
     * from the construct set so a construct reload does not drop them.
     */
    private static final java.util.Map<Integer, StructureDefinition> SINGLES = new java.util.concurrent.ConcurrentHashMap<>();

    private static volatile Collection<StructureDefinition> installed = java.util.List.of();

    /** Load time only: the construct set, replacing the last one. */
    public static synchronized void install(Collection<StructureDefinition> defs)
    {
        installed = java.util.List.copyOf(defs.stream().filter(java.util.Objects::nonNull).toList());
        publish();
    }

    /** One structure, published beside the installed set (replacing one of the same name). */
    public static synchronized void put(StructureDefinition def)
    {
        SINGLES.put(def.id(), def);
        publish();
    }

    private static void publish()
    {
        StructureDefinition[] table = new StructureDefinition[Math.max(NAMES.size(), 1)];
        for (StructureDefinition def : installed)
        {
            if (def.id() > 0 && def.id() < table.length) table[def.id()] = def;
        }
        for (StructureDefinition def : SINGLES.values())
        {
            if (def.id() > 0 && def.id() < table.length) table[def.id()] = def;
        }
        byId = table;
    }
}
