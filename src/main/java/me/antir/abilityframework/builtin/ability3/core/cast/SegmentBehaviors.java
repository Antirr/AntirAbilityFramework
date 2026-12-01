package me.antir.abilityframework.builtin.ability3.core.cast;

import me.antir.abilityframework.builtin.ability3.core.program.Segment;

import java.util.Arrays;

/**
 * The kind -> {@link SegmentBehavior} table. What the {@code isCharge()} branches scattered
 * through {@link CastRuntime} collapsed into: adding a segment kind is now one registration
 * instead of a new case in arm, pulse, complete and interrupt.
 *
 * <p>Indexed by {@link Segment#kind} because the kinds are a small dense byte space owned by the
 * lowering, and the lookup sits on the per-tick pulse path.
 */
public final class SegmentBehaviors
{
    /** Sized for the declared kinds with headroom; grow with the kind space, not with content. */
    private static final SegmentBehavior[] BY_KIND = new SegmentBehavior[8];

    static
    {
        Arrays.fill(BY_KIND, SegmentBehavior.NONE);
        BY_KIND[Segment.KIND_CHARGE] = ChargeBehavior.INSTANCE;
    }

    private SegmentBehaviors() {}

    /** The behavior for a segment; {@link SegmentBehavior#NONE} for the kinds that only wait. */
    public static SegmentBehavior of(Segment segment)
    {
        if (segment == null) return SegmentBehavior.NONE;
        byte kind = segment.kind;
        return kind >= 0 && kind < BY_KIND.length ? BY_KIND[kind] : SegmentBehavior.NONE;
    }

    /**
     * Registers the behavior for a kind — the extension seam for a host mod adding one. Call
     * during module init, before any program compiles.
     */
    public static void register(byte kind, SegmentBehavior behavior)
    {
        if (kind < 0 || kind >= BY_KIND.length)
            throw new IllegalArgumentException("segment kind out of range: " + kind);
        BY_KIND[kind] = behavior != null ? behavior : SegmentBehavior.NONE;
    }
}
