package me.antir.abilityframework.builtin.ability.data.cast;

import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;

/**
 * Interned input kinds a move may be bound to ({@code Primary}, {@code Secondary}, {@code Use},
 * {@code Pick}, or any name a project's interaction assets use). Interned rather than an enum so a
 * host project can add buttons. The input picks which of an ability's moves a press means; the
 * loadout slot picks the ability.
 *
 * <p>Ids are first-seen order: never persist one, persist the spelling.
 */
public final class Inputs
{
    private static final Names NAMES = new Names("ability input", 1 << 8);

    /** No button (scripted cast, NPC, command). Index 0 is reserved on the empty spelling. */
    public static final int NONE = 0;

    static
    {
        NAMES.intern("");
    }

    private Inputs() {}

    /** Load time only. */
    public static int intern(@Nullable String name) {
        return name == null || name.isEmpty() ? NONE : NAMES.intern(name);
    }

    /** Runtime lookup without interning (the table throws when full); unknown reads as {@link #NONE}. */
    public static int indexOf(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return NONE;
        int index = NAMES.indexOf(name);
        return index == Names.UNKNOWN ? NONE : index;
    }

    /** Diagnostics only. */
    public static String name(int id)
    {
        String found = NAMES.name(id);
        return found != null ? found : "";
    }

    /** What a bind table sizes its per-input index from. */
    public static int count() {
        return NAMES.size();
    }
}
