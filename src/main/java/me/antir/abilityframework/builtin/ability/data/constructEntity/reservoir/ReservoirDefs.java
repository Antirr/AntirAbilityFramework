package me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir;

import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.Collection;

/**
 * The published table of compiled reservoirs, indexed by interned id. Same model as {@code AreaDefs}:
 * live components re-resolve by id (hot reload), and {@link #NAMES} is never cleared because ids are
 * persisted. Reservoirs are only declared inline, interned as {@code "Construct/<id>"}.
 */
public final class ReservoirDefs
{
    private static final ReservoirDefinition[] EMPTY = new ReservoirDefinition[0];

    public static final Names NAMES = new Names("reservoir", 1 << 10);

    /** Sparse: a name with no definition has a null here. */
    private static volatile ReservoirDefinition[] byId = EMPTY;

    static
    {
        // Index 0 is "no reservoir", so an unstamped component can never read as one.
        NAMES.intern("");
    }

    private ReservoirDefs() {}

    /** Mints on first sight. Compile and command time. */
    public static int id(String name) {
        return NAMES.intern(name);
    }

    @Nullable
    public static String nameOf(int id) {
        return NAMES.name(id);
    }

    @Nullable
    public static ReservoirDefinition byId(int id)
    {
        ReservoirDefinition[] snapshot = byId;
        return id > 0 && id < snapshot.length ? snapshot[id] : null;
    }

    /** Replaces the table. Load time only. Sized to the intern table. */
    public static void install(Collection<ReservoirDefinition> defs)
    {
        ReservoirDefinition[] table = new ReservoirDefinition[Math.max(NAMES.size(), 1)];
        for (ReservoirDefinition def : defs)
        {
            if (def == null) continue;
            if (def.id() > 0 && def.id() < table.length) table[def.id()] = def;
        }
        byId = table;
    }
}
