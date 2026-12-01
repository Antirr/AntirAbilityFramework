package me.antir.abilityframework.builtin.ability.data.constructEntity.structure;

import me.antir.abilityframework.builtin.ability.data.world.BlockLedger;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;

/**
 * The named layers a structure writes into, and bit masks over them. A layer lets one position carry
 * several {@link BlockLedger} rows, and names let a row decline another's ground
 * ({@code "Skip": ["Pillars"]}) without knowing its shape.
 *
 * <ul>
 * <li>{@code Figures} (0) and {@code Decorations} (1) are predefined.</li>
 * <li>Names are interned globally (so merging domes agree) and per session in first-seen order; only
 *     the byte is stored, never compared across runs.</li>
 * </ul>
 */
public final class Layers
{
    /** Default layer for figures. */
    public static final byte FIGURES = 0;

    /** Default layer for decorations. */
    public static final byte DECORATIONS = 1;

    /** {@code "Skip": "Any"}. */
    public static final int ANY = -1;

    public static final int NONE = 0;

    private static final Names NAMES = new Names("structure-layer", BlockLedger.MAX_LAYERS);

    static
    {
        NAMES.intern("Figures");
        NAMES.intern("Decorations");
    }

    private Layers() {}

    /** Assigns on first sight; -1 when the table is full (reported by the compiler). */
    public static int intern(String name)
    {
        if (name.isEmpty()) return DECORATIONS;
        try
        {
            return NAMES.intern(name);
        }
        catch (IllegalStateException full)
        {
            return -1;
        }
    }

    /** Never assigns; {@link Names#UNKNOWN} when unseen. */
    public static int indexOf(@Nullable String name) {
        return NAMES.indexOf(name);
    }

    @Nullable
    public static String nameOf(int layer) {
        return NAMES.name(layer);
    }

    public static int mask(int layer) {
        return layer >= 0 && layer < BlockLedger.MAX_LAYERS ? 1 << layer : NONE;
    }
}
