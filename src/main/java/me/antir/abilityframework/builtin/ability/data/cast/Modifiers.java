package me.antir.abilityframework.builtin.ability.data.cast;

import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Every chord (modifier + button) any ability binds, folded into one table at load.
 *
 * <ul>
 * <li>A chord is just another {@link Inputs} id: {@code "Interaction": "Use", "Modifier": "Alt"}
 *     binds {@code Use^Alt} through the normal bind table. The base is already gesture-derived, so
 *     {@code "Taps": 2} plus {@code "Modifier": "Alt"} gives {@code Use#2^Alt}.</li>
 * <li>A held modifier never eats a press. If nothing declares the chord, {@link #apply} returns
 *     {@link Inputs#NONE} and the caller keeps the plain button; if the addressed ability does not
 *     bind it, the request falls back via {@code CastRequest#fallbackInput}.</li>
 * <li>Modifier names have their own id space so {@code "Interaction": "Alt"} cannot create an
 *     unpressable bind. Ids are first-seen order: never persist one.</li>
 * </ul>
 */
public final class Modifiers
{
    private static final Names NAMES = new Names("ability modifier", 1 << 8);

    /** Unmodified press, and what a released key reads as. */
    public static final int NONE = 0;

    static
    {
        // Reserve index 0 on the empty spelling, like Inputs.NONE.
        NAMES.intern("");
    }

    private Modifiers() {}

    // ======================== NAMES ========================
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
    public static String name(int modifier)
    {
        String found = NAMES.name(modifier);
        return found != null ? found : "";
    }

    // ======================== THE PUBLISHED TABLE ========================
    // Immutable snapshot behind a volatile: written on the asset thread, read on world threads.
    private static volatile Int2IntMap table = empty();

    private static Int2IntMap empty()
    {
        Int2IntOpenHashMap map = new Int2IntOpenHashMap();
        map.defaultReturnValue(Inputs.NONE);
        return map;
    }

    /** Chords gathered while assets compile; {@code [key, chord]} rows. */
    private static final List<int[]> PENDING = new ArrayList<>();

    /** Called once, before the first asset is read. */
    public static synchronized void beginLoad() {
        PENDING.clear();
    }

    /**
     * Declares a chord and returns the {@link Inputs} id its moves bind. The id is derived from the
     * pair, so every ability writing {@code Use}+{@code Alt} shares it.
     *
     * @param base the unmodified input, already gesture-derived
     * @return the chord's input id, or {@code base} when either half is absent
     */
    public static synchronized int intern(int base, @Nullable String modifier)
    {
        if (base == Inputs.NONE || modifier == null || modifier.isEmpty()) return base;

        int id = intern(modifier);
        if (id == NONE) return base;

        int chord = Inputs.intern(Inputs.name(base) + '^' + name(id));
        int key = key(base, id);
        // The same chord from another ability is the same row.
        for (int[] existing : PENDING)
        {
            if (existing[0] == key) return chord;
        }
        PENDING.add(new int[] { key, chord });
        return chord;
    }

    /** Called once, at the end of a load. */
    public static synchronized void install()
    {
        if (PENDING.isEmpty())
        {
            table = empty();
            return;
        }

        Int2IntOpenHashMap map = new Int2IntOpenHashMap(PENDING.size());
        map.defaultReturnValue(Inputs.NONE);
        for (int[] row : PENDING) map.put(row[0], row[1]);
        table = map;

        PENDING.clear();
    }

    /** Inputs and modifiers are each capped at 256, so the pair packs into 16 bits. */
    private static int key(int base, int modifier) {
        return (base << 8) | modifier;
    }

    // ======================== RUNTIME ========================
    /** False lets the press path skip reading the held modifier entirely. */
    public static boolean any() {
        return !table.isEmpty();
    }

    /** The chord id, or {@link Inputs#NONE} when nothing declares the pair (caller keeps the plain button). */
    public static int apply(int base, int modifier)
    {
        if (base == Inputs.NONE || modifier == NONE) return Inputs.NONE;
        return table.get(key(base, modifier));
    }
}
