package me.antir.abilityframework.builtin.ability.data.world;

import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import it.unimi.dsi.fastutil.ints.IntArrayList;

import javax.annotation.Nullable;

/**
 * The sections of ONE column a run wrote into, for {@link #refresh} (see TELLING THE CLIENT in
 * {@link Blocks}). Any section Y: a cubic world has sections below zero and above the old ten.
 *
 * <p>A 64-bit window centred on the first section marked covers any real carve (2048 blocks of height)
 * with no allocation; a mark outside it goes to a short spill list instead of being dropped.
 */
public final class TouchedSections
{
    /** Section Y of bit 0; {@code Integer.MIN_VALUE} until the first mark. */
    private int base = Integer.MIN_VALUE;
    private long mask;
    @Nullable
    private IntArrayList spill;

    /** Marks the 32-block section {@code y} falls in. */
    public void mark(int y)
    {
        int section = ChunkUtil.chunkCoordinate(y);
        if (this.base == Integer.MIN_VALUE) this.base = section - 32;

        int bit = section - this.base;
        if (bit >= 0 && bit < 64)
        {
            this.mask |= 1L << bit;
            return;
        }
        if (this.spill == null) this.spill = new IntArrayList(4);
        if (!this.spill.contains(section)) this.spill.add(section);
    }

    public boolean isEmpty() {
        return this.base == Integer.MIN_VALUE;
    }

    /** Drops cached packets of every marked section. World thread, in the same closure as the writes. */
    public void refresh(@Nullable BlockColumn column)
    {
        if (column == null || isEmpty()) return;

        long bits = this.mask;
        while (bits != 0L)
        {
            int bit = Long.numberOfTrailingZeros(bits);
            bits &= bits - 1;
            invalidate(column, this.base + bit);
        }
        if (this.spill == null) return;

        for (int i = 0; i < this.spill.size(); i++) invalidate(column, this.spill.getInt(i));
    }

    /** One section, for a single write. */
    public static void refresh(@Nullable BlockColumn column, int y)
    {
        if (column == null) return;

        invalidate(column, ChunkUtil.chunkCoordinate(y));
    }

    private static void invalidate(BlockColumn column, int section)
    {
        BlockSection blocks = column.blocks(section << 5);
        if (blocks != null) blocks.invalidate();
    }
}
