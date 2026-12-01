package me.antir.abilityframework.builtin.ability.data;

import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;
import me.antir.abilityframework.builtin.ability.data.values.FieldPath;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * The one handle every table uses for an ability: storage and unlock rows, loadout slots, the program
 * table, a running cast. One canonical instance per id, so two keys are the same ability exactly when
 * they are {@code ==}.
 *
 * <ul>
 * <li>Persists as its {@link #name()}. The {@link #index()} is {@link FieldPath#ABILITIES}'s, assigned
 *     in first-seen order, and is never saved: it shifts with the asset set.</li>
 * <li>Case-insensitive, like every id comparison the rows and bars made before it: {@code fire_ball}
 *     and {@code Fire_Ball} are one key, spelled the way the compiled asset spells it.</li>
 * <li>{@link #of} never assigns an index, so save junk and typos cannot burn a slot in the bounded
 *     table (which throws when full). Only {@link #intern} does, at compile time. A key made by
 *     {@code of} is the same object {@code intern} later binds, so every row and slot holding it
 *     resolves at that moment with no cache to invalidate.</li>
 * <li>The intern table is never cleared, so a bound index stays bound for the process. An ability
 *     removed by a reload keeps its key and index; the program table just answers null for it.</li>
 * </ul>
 */
public final class AbilityKey implements Comparable<AbilityKey>
{
    public static final AbilityKey[] EMPTY_ARRAY = new AbilityKey[0];

    /** The absent ability: an empty loadout slot, a row with no id. Never interned, never resolves. */
    public static final AbilityKey NONE = new AbilityKey("");

    /** Folds case the way {@link String#equalsIgnoreCase} compares, so equal ids hash alike. */
    private static final Hash.Strategy<String> IGNORE_CASE = new Hash.Strategy<>()
    {
        @Override
        public int hashCode(String name)
        {
            if (name == null) return 0;
            int hash = 0;
            for (int i = 0; i < name.length(); i++)
                hash = 31 * hash + Character.toLowerCase(Character.toUpperCase(name.charAt(i)));
            return hash;
        }

        @Override
        public boolean equals(String a, String b) {
            return a == null ? b == null : a.equalsIgnoreCase(b);
        }
    };

    /** Copy-on-write: lookups are lock-free, and a new id is rare (compile, or a save naming an unloaded ability). */
    private static volatile Object2ObjectOpenCustomHashMap<String, AbilityKey> byName =
        new Object2ObjectOpenCustomHashMap<>(IGNORE_CASE);

    private static volatile AbilityKey[] byIndex = EMPTY_ARRAY;

    private volatile String name;
    private volatile int index = Names.UNKNOWN;

    private AbilityKey(String name)
    {
        this.name = name;
    }

    // ======================== LOOKUP ========================
    /**
     * The key for an id, made if this is the first time it is seen. Assigns no index: use it for ids
     * from saves, commands and callers, where the ability may not exist.
     */
    public static AbilityKey of(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return NONE;

        AbilityKey existing = byName.get(name);
        return existing != null ? existing : create(name);
    }

    /** The key for an id only if one exists; for read-only questions that must not remember a typo. */
    @Nullable
    public static AbilityKey find(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return null;
        return byName.get(name);
    }

    /** The key bound to an interned index, or null. */
    @Nullable
    public static AbilityKey byIndex(int index)
    {
        AbilityKey[] table = byIndex;
        return index >= 0 && index < table.length ? table[index] : null;
    }

    /** One past the highest bound index; sizes an array indexed by {@link #index()}. */
    public static int indexCount() {
        return byIndex.length;
    }

    // ======================== INTERNING ========================
    /**
     * Binds an index to the key, assigning one on first sight. Compile time only: every name that
     * reaches here takes a slot in the bounded table for the life of the process.
     */
    public static AbilityKey intern(String name)
    {
        AbilityKey key = of(name);
        if (key == NONE) throw new IllegalArgumentException("an ability id cannot be empty");
        if (key.index == Names.UNKNOWN) bind(key);
        return key;
    }

    /**
     * {@link #intern} for the asset that DEFINES the ability: the key also adopts the asset's
     * spelling, so a save that first introduced it in another case is rewritten to match.
     */
    public static AbilityKey define(String name)
    {
        AbilityKey key = of(name);
        if (key == NONE) throw new IllegalArgumentException("an ability id cannot be empty");

        // Before binding, so the intern table records the asset's spelling too.
        key.name = name;
        if (key.index == Names.UNKNOWN) bind(key);
        return key;
    }

    private static synchronized AbilityKey create(String name)
    {
        AbilityKey existing = byName.get(name);
        if (existing != null) return existing;

        AbilityKey key = new AbilityKey(name);
        Object2ObjectOpenCustomHashMap<String, AbilityKey> next = new Object2ObjectOpenCustomHashMap<>(byName, IGNORE_CASE);
        next.put(name, key);
        byName = next;
        return key;
    }

    private static synchronized void bind(AbilityKey key)
    {
        if (key.index != Names.UNKNOWN) return;

        int index = FieldPath.ABILITIES.intern(key.name);
        AbilityKey[] table = byIndex;
        if (index >= table.length)
        {
            table = Arrays.copyOf(table, Math.max(index + 1, table.length * 2));
        }
        else
        {
            table = table.clone();
        }
        table[index] = key;
        byIndex = table;
        key.index = index;
    }

    // ======================== IDENTITY ========================
    public String name() {
        return this.name;
    }

    /** The interned index, or {@link Names#UNKNOWN} while no asset has compiled under this id. */
    public int index() {
        return this.index;
    }

    public boolean isNone() {
        return this == NONE;
    }

    public boolean isBound() {
        return this.index != Names.UNKNOWN;
    }

    /** Whether this key is spelled {@code name}, ignoring case. For a caller still holding a string. */
    public boolean is(@Nullable String name) {
        return name != null && this.name.equalsIgnoreCase(name);
    }

    /** Listings sort by name, ignoring case. */
    @Override
    public int compareTo(AbilityKey other) {
        return String.CASE_INSENSITIVE_ORDER.compare(this.name, other.name);
    }

    @Override
    public String toString() {
        return this.name;
    }

    // ======================== ARRAYS ========================
    /** Keys for a saved id array; a null or empty entry becomes {@link #NONE}. */
    public static AbilityKey[] ofAll(@Nullable String[] names)
    {
        if (names == null || names.length == 0) return EMPTY_ARRAY;

        AbilityKey[] keys = new AbilityKey[names.length];
        for (int i = 0; i < names.length; i++)
            keys[i] = of(names[i]);
        return keys;
    }

    /** The saved form of a key array: names, with {@link #NONE} as an empty string. */
    public static String[] namesOf(AbilityKey[] keys)
    {
        String[] names = new String[keys.length];
        for (int i = 0; i < keys.length; i++)
            names[i] = keys[i].name;
        return names;
    }
}
