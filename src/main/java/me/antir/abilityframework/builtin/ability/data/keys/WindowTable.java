package me.antir.abilityframework.builtin.ability.data.keys;

import java.util.Arrays;

/**
 * Per-slot multiplicative contributions keyed by window: a key composes as
 * {@code base x product(window contributions)}. A window is the nearest enclosing phase node, so a
 * charge ladder resolves to the tier reached, not the product of every tier passed. Flat parallel
 * arrays; no allocation until a window is written.
 */
public final class WindowTable
{
    private static final int[] NO_INTS = new int[0];
    private static final float[] NO_FLOATS = new float[0];

    /** Shared empty table. Never written: the holder replaces it before a {@link #put}. */
    public static final WindowTable EMPTY = new WindowTable();

    private int[] slot = NO_INTS;
    private int[] window = NO_INTS;
    private float[] factor = NO_FLOATS;
    private int count;

    public boolean isEmpty() {
        return this.count == 0;
    }

    /**
     * Sets this window's contribution for a slot, REPLACING whatever the same window set before.
     * A different window on the same slot is a separate entry and both multiply.
     */
    public void put(int slotIndex, int windowId, float value)
    {
        for (int i = 0; i < this.count; i++)
        {
            if (this.slot[i] == slotIndex && this.window[i] == windowId)
            {
                this.factor[i] = value;
                return;
            }
        }

        if (this.count == this.slot.length) grow();
        this.slot[this.count] = slotIndex;
        this.window[this.count] = windowId;
        this.factor[this.count] = value;
        this.count++;
    }

    /** The product of every window contribution for a slot; 1 when there are none. */
    public float productFor(int slotIndex)
    {
        double product = 1.0;
        for (int i = 0; i < this.count; i++)
        {
            if (this.slot[i] == slotIndex) product *= this.factor[i];
        }
        return (float) product;
    }

    /** Drops every contribution for a slot (a {@code Set} on that key). */
    public void clearSlot(int slotIndex)
    {
        for (int i = this.count - 1; i >= 0; i--)
        {
            if (this.slot[i] != slotIndex) continue;
            int last = --this.count;
            this.slot[i] = this.slot[last];
            this.window[i] = this.window[last];
            this.factor[i] = this.factor[last];
        }
    }

    private void grow()
    {
        int capacity = this.count == 0 ? 2 : this.count * 2;
        this.slot = Arrays.copyOf(this.slot, capacity);
        this.window = Arrays.copyOf(this.window, capacity);
        this.factor = Arrays.copyOf(this.factor, capacity);
    }

    public WindowTable copy()
    {
        WindowTable copy = new WindowTable();
        if (this.count == 0) return copy;
        copy.slot = this.slot.clone();
        copy.window = this.window.clone();
        copy.factor = this.factor.clone();
        copy.count = this.count;
        return copy;
    }
}
