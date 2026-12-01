package me.antir.abilityframework.builtin.ability.data.registry;

import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityDefinition;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.Collection;

/**
 * The published table of compiled constructs, installed wholesale on load.
 *
 * <ul>
 * <li>A live construct holds its definition by index and re-resolves here, so a hot reload reaches
 *     constructs already in the world (unlike a running cast, which keeps its snapshot).</li>
 * <li>{@link #NAMES} holds definition ids only. Spawn group names live in {@code AbilityRefs.KEYS};
 *     interning them here too would give one spelling two numbers.</li>
 * </ul>
 */
public final class ConstructEntityRegistry
{
    public static final Names NAMES = new Names("construct", 1 << 14);

    private static volatile ConstructEntityDefinition[] byIndex = new ConstructEntityDefinition[0];

    static
    {
        // Index 0 is "no construct", so an unstamped entity can never read as one.
        NAMES.intern("");
    }

    private ConstructEntityRegistry() {}

    /** Replaces the whole table. Load time only. */
    public static void install(Collection<ConstructEntityDefinition> defs)
    {
        int width = NAMES.size();
        ConstructEntityDefinition[] table = new ConstructEntityDefinition[width];
        for (ConstructEntityDefinition def : defs)
        {
            if (def != null && def.index() >= 0 && def.index() < width) table[def.index()] = def;
        }
        byIndex = table;
    }

    @Nullable
    public static ConstructEntityDefinition of(int index)
    {
        ConstructEntityDefinition[] snapshot = byIndex;
        return index > 0 && index < snapshot.length ? snapshot[index] : null;
    }

    @Nullable
    public static ConstructEntityDefinition of(@Nullable String id)
    {
        if (id == null || id.isEmpty()) return null;
        int index = NAMES.indexOf(id);
        return index == Names.UNKNOWN ? null : of(index);
    }

    /**
     * Interns rather than looks up because an ability naming a construct may compile before the
     * construct's own file. Load time only.
     */
    public static int intern(@Nullable String id) {
        return id == null || id.isEmpty() ? 0 : NAMES.intern(id);
    }

    /** Sorted; for tab-completion and listings, not hot paths. */
    public static java.util.List<String> ids()
    {
        ConstructEntityDefinition[] snapshot = byIndex;
        java.util.List<String> out = new java.util.ArrayList<>();
        for (ConstructEntityDefinition def : snapshot)
        {
            if (def != null) out.add(def.id());
        }
        out.sort(String::compareToIgnoreCase);
        return out;
    }
}
