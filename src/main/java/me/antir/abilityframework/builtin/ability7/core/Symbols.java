package me.antir.abilityframework.builtin.ability7.core;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

import java.util.Arrays;

/**
 * The one interner (D13): groups, statuses, events and labels all become small ints here. Ids are
 * stable for the life of the process, so compiled definitions can hold them across reloads.
 */
public final class Symbols
{
    private static final Object2IntOpenHashMap<String> IDS = new Object2IntOpenHashMap<>();
    /** Copied on every intern (rare, mostly at link time), so {@link #name} reads without the lock. */
    private static volatile String[] NAMES = new String[0];
    /** Bit per label, for the first 64 labels the server ever sees. */
    private static final Object2IntOpenHashMap<String> LABEL_BITS = new Object2IntOpenHashMap<>();

    static
    {
        IDS.defaultReturnValue(-1);
        LABEL_BITS.defaultReturnValue(-1);
        intern("");
    }

    private Symbols() {}

    public static synchronized int intern(String name)
    {
        int id = IDS.getInt(name);
        if (id >= 0) return id;
        String[] names = NAMES;
        id = names.length;
        String[] grown = Arrays.copyOf(names, id + 1);
        grown[id] = name;
        IDS.put(name, id);
        NAMES = grown;
        return id;
    }

    public static String name(int id)
    {
        String[] names = NAMES;
        return id >= 0 && id < names.length ? names[id] : "?";
    }

    /** The bit a label occupies in a {@code long} mask, or -1 when all 64 are taken. */
    public static synchronized int labelBit(String label)
    {
        int bit = LABEL_BITS.getInt(label);
        if (bit >= 0) return bit;
        if (LABEL_BITS.size() >= 64) return -1;
        bit = LABEL_BITS.size();
        LABEL_BITS.put(label, bit);
        return bit;
    }

    /**
     * A mask holding every label and every one of its parents: {@code Technique.Blue} sets
     * {@code Technique} and {@code Technique.Blue}, so a target of {@code Technique} reaches it.
     */
    public static long labelMask(String[] labels)
    {
        long mask = 0L;
        for (String label : labels)
        {
            int dot = -1;
            do
            {
                dot = label.indexOf('.', dot + 1);
                String prefix = dot < 0 ? label : label.substring(0, dot);
                int bit = labelBit(prefix);
                if (bit >= 0) mask |= 1L << bit;
            }
            while (dot >= 0);
        }
        return mask;
    }

    /** A mask holding exactly these labels (for matching). */
    public static long exactMask(String[] labels)
    {
        long mask = 0L;
        for (String label : labels)
        {
            int bit = labelBit(label);
            if (bit >= 0) mask |= 1L << bit;
        }
        return mask;
    }
}
