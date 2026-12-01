package me.antir.abilityframework.builtin.ability.data.marker;

import me.antir.abilityframework.builtin.ability.data.program.Program;

import javax.annotation.Nullable;

/**
 * One compiled marker, from an {@code Ability/Markers/*.json} file or an inline {@code Mark}.
 *
 * <ul>
 * <li>Reactions are ordinary {@link Program}s (own cast scratch): {@code Require} filters,
 *     {@code Caster} is the carrier, {@code Target} the signal's other side.</li>
 * <li>{@code "Data": { "Amp": 1.5 }} declares ordinary data keys, read in a reaction as {@code $Amp}.</li>
 * <li>{@link #dataKeys} is in definition order (a row's float order); a reaction's slot order may
 *     differ, so seeding looks up per key.</li>
 * </ul>
 */
public final class MarkerDef
{
    private static final int[] NO_INTS = new int[0];
    private static final Program[] NO_PROGRAMS = new Program[0];
    private static final float[] NO_FLOATS = new float[0];
    private static final String[] NO_NAMES = new String[0];

    private final String name;
    private final int id;

    /** Seconds before the mark comes off; 0 = until removed. Independent of {@link #uses}. */
    private final float duration;

    /** Reactions before the mark comes off; 0 = unlimited. */
    private final int uses;

    private final boolean persist;

    /**
     * Drop the mark when the placing technique stops being selected (e.g. an armed Maximum).
     * {@code LoadoutSystems.MarkFocus} enforces it, only for marks on the placer themselves.
     */
    private final boolean focused;

    /** Data key ids in definition order (a row's float order). */
    private final int[] dataKeys;
    /** Authored names parallel to {@link #dataKeys}, for overrides at the {@code Mark} site. */
    private final String[] dataNames;
    private final float[] defaults;

    /** Parallel to {@link #reactions}. */
    private final int[] signals;
    private final Program[] reactions;
    private final long signalMask;

    public MarkerDef(String name, int id, float duration, int uses, boolean persist, boolean focused,
                     @Nullable int[] dataKeys, @Nullable String[] dataNames, @Nullable float[] defaults,
                     @Nullable int[] signals, @Nullable Program[] reactions)
    {
        this.name = name;
        this.id = id;
        this.duration = Math.max(0.0f, duration);
        this.uses = Math.max(0, uses);
        this.persist = persist;
        this.focused = focused;
        this.dataKeys = dataKeys != null ? dataKeys : NO_INTS;
        this.dataNames = dataNames != null ? dataNames : NO_NAMES;
        this.defaults = defaults != null ? defaults : NO_FLOATS;
        this.signals = signals != null ? signals : NO_INTS;
        this.reactions = reactions != null ? reactions : NO_PROGRAMS;

        long mask = 0L;
        for (int signal : this.signals)
        {
            long bit = MarkerSignal.bit(signal);
            // A signal past the mask width sets every bit: a false positive only costs a scan.
            mask |= bit != 0L ? bit : ~0L;
        }
        this.signalMask = mask;
    }

    public String name() {
        return this.name;
    }

    public int id() {
        return this.id;
    }

    public float duration() {
        return this.duration;
    }

    public int uses() {
        return this.uses;
    }

    public boolean persists() {
        return this.persist;
    }

    public boolean focused() {
        return this.focused;
    }

    public int dataCount() {
        return this.dataKeys.length;
    }

    public int dataKeyAt(int slot) {
        return this.dataKeys[slot];
    }

    public String[] dataNames() {
        return this.dataNames;
    }

    public float[] defaults() {
        return this.defaults;
    }

    public long signalMask() {
        return this.signalMask;
    }

    /** The slot of an authored data name (a {@code Mark}-site override), or -1. */
    public int slotOf(@Nullable String dataName)
    {
        if (dataName == null) return -1;
        for (int slot = 0; slot < this.dataNames.length; slot++)
        {
            if (this.dataNames[slot].equals(dataName)) return slot;
        }
        return -1;
    }

    /** What to run for a signal, or null when this mark ignores it. */
    @Nullable
    public Program reactionTo(int signalId)
    {
        for (int i = 0; i < this.signals.length; i++)
        {
            if (this.signals[i] == signalId) return this.reactions[i];
        }
        return null;
    }

    @Override
    public String toString()
    {
        return "MarkerDef{" + this.name + (this.duration > 0.0f ? ", " + this.duration + "s" : "")
            + (this.uses > 0 ? ", x" + this.uses : "")
            + (this.reactions.length > 0 ? ", " + this.reactions.length + " reactions" : "") + "}";
    }
}
