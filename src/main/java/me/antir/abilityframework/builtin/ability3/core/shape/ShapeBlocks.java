package me.antir.abilityframework.builtin.ability3.core.shape;

/**
 * A shape's baked block view: a slice [start, end) of a packed offset array sorted
 * center-out (design doc 8.6). Radially-symmetric shapes share ONE family array — any
 * ball is a prefix, any shell a contiguous range — so the slice indexes are the only
 * per-shape state. Center-out order makes per-pulse caps destroy inner blocks first.
 *
 * <p>Offsets pack as three 10-bit signed components: {@code ((x+512)<<20)|((y+512)<<10)|(z+512)}.
 */
public final class ShapeBlocks
{
    private final int[] packed;
    private final int start;
    private final int end;

    public ShapeBlocks(int[] packed, int start, int end)
    {
        this.packed = packed;
        this.start = start;
        this.end = end;
    }

    public static int pack(int x, int y, int z) {
        return ((x + 512) << 20) | ((y + 512) << 10) | (z + 512);
    }

    public static int unpackX(int packed) {
        return ((packed >>> 20) & 0x3FF) - 512;
    }

    public static int unpackY(int packed) {
        return ((packed >>> 10) & 0x3FF) - 512;
    }

    public static int unpackZ(int packed) {
        return (packed & 0x3FF) - 512;
    }

    public int[] packed() {
        return packed;
    }

    public int start() {
        return start;
    }

    public int end() {
        return end;
    }

    public int count() {
        return end - start;
    }
}
