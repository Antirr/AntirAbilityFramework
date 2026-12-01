package me.antir.abilityframework.builtin.ability.data.constructEntity.structure;

import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import me.antir.abilityframework.builtin.ability.data.values.Value;

import javax.annotation.Nullable;

/**
 * One shape to write and the block to write into it. A structure is a list of these (outer shell, inner
 * shell, floor disk, hollowed interior), each with its own block, thickness and overwrite rules.
 *
 * <p>Scanned, not enumerated: a figure is walked over its bounding box testing membership, so the walk
 * state is one integer and a build paced over many ticks stores only a cursor.
 */
public final class Figure
{
    /** Hollow spherical band {@link #thickness} blocks thick (dome). */
    public static final byte SHELL = 0;
    /** Solid sphere (hollows an interior when its block is air). */
    public static final byte FILL = 1;
    /** Filled XZ circle, {@link #depth} blocks deep (floor). */
    public static final byte DISK = 2;
    /** Hollow rectangular shell (room). */
    public static final byte BOX = 3;

    /** Solid rectangular block; hollows a {@link #BOX} (a spherical carve would miss the corners). */
    public static final byte CUBE = 4;

    /**
     * Writes only into air or clutter (grass, flowers, torches: blocks the engine calls insubstantial),
     * so a veil clips at terrain without being perforated by a meadow.
     */
    public static final byte REPLACE_AIR = 0;
    public static final byte REPLACE_ALL = 1;

    /**
     * Writes only where terrain already stands (clutter counts as nothing): re-themes a place without
     * changing its shape. Requires a ledger, since writing over real terrain cannot be undone by
     * clearing to air.
     */
    public static final byte REPLACE_SOLID = 3;

    /**
     * Writes wherever terrain or clutter stands. For hollowing (takes plants poking through a laid floor)
     * and claiming; unlike {@link #REPLACE_ALL}, records ledger rows only for what it actually takes.
     */
    public static final byte REPLACE_OCCUPIED = 4;

    /** Writes only into literal air (clutter obstructs): lattices threading between existing blocks. */
    public static final byte REPLACE_EMPTY = 2;

    /** Default: writes over what this structure already built. */
    public static final byte OVERLAP_OVERWRITE = 0;

    /**
     * Declines positions this structure already built, so a full-width floor meets a dome's shell
     * exactly at any radius. Needs a ledger, so no-op under {@code Restore: Never}.
     */
    public static final byte OVERLAP_SKIP = 1;

    /** Default: drain a cell only where a block is written (blocks and fluids are separate palettes). */
    public static final byte FLUIDS_AUTO = 0;

    /**
     * Drain every covered cell. With no {@code Block} this is a pure drain that makes a dome's interior
     * dry and restores the water later. Costs a ledger row per covered position.
     */
    public static final byte FLUIDS_CLEAR = 1;

    /** Leave the fluid layer alone. */
    public static final byte FLUIDS_KEEP = 2;

    /** {@link #blockId()} for a figure that writes no block; legal only with {@link #FLUIDS_CLEAR}. */
    public static final int NO_BLOCK = Integer.MIN_VALUE;

    public static final byte CLIP_NONE = 0;

    /**
     * Also clip to the sphere of this figure's radius. A disk inside a dome otherwise pokes out on the
     * cardinal axes (the sphere narrows below centre, the disk does not); paired with
     * {@link #OVERLAP_SKIP} the two meet exactly. Opt-in: a floor under a box wants square corners.
     */
    public static final byte CLIP_SPHERE = 1;

    private final byte kind;
    private final byte replace;

    private final byte fluids;

    private final byte overlap;

    private final byte clip;

    /** Resolved at spawn against the construct's stamped params. */
    private final Value radius;

    /** Band thickness for a shell or box; 0 lets {@link #thicknessFor} choose by radius. */
    private final int thickness;

    /** Disk only: blocks below the centre, and layers deep. */
    private final int yOffset;
    private final int depth;

    /**
     * Lowest offset from the centre this figure reaches ({@link #NO_FLOOR} for none), in blocks. Stops a
     * spherical carve from taking the ground out from under the floor.
     */
    private final int floor;

    public static final int NO_FLOOR = Integer.MIN_VALUE;

    /** Vertical half-extent for a box; falls back to the radius. */
    @Nullable
    private final Value height;

    /**
     * Half-extent along the figure's own Z for a box (falls back to the radius). Lets a box be a
     * corridor, which is what gives {@code Facing: Caster} something to rotate.
     */
    @Nullable
    private final Value length;

    /** Resolved at compile, so a misspelling is a load error. */
    private final int blockId;

    /**
     * Carried because the engine's {@code setBlock} requires a non-null {@code BlockType}; a null fails
     * silently inside the deferred world-thread closure.
     */
    @Nullable
    private final BlockType blockType;

    /**
     * Block written where the cell directly above is open ({@link #NO_BLOCK} for none): sorts ground from
     * wall per position in any terrain, in the same pass.
     */
    private final int surfaceBlockId;

    @Nullable
    private final BlockType surfaceBlockType;

    private final Schedule schedule;

    /** Ledger layer written into; {@link Layers#FIGURES} by default. */
    private final byte layer;

    /**
     * Layers this declines to write over ({@link Layers}). Unlike {@link #overlap} (anything this
     * structure wrote), this names layers, e.g. stop at a colonnade but pave over the shell.
     */
    private final int skip;

    public Figure(byte kind, byte replace, Value radius, int thickness, int yOffset, int depth,
                  @Nullable Value height, int blockId, @Nullable BlockType blockType, byte overlap,
                  byte clip, @Nullable Value length, byte fluids, Schedule schedule, byte layer,
                  int skip, int surfaceBlockId, @Nullable BlockType surfaceBlockType, int floor)
    {
        this.floor = floor;
        this.surfaceBlockId = surfaceBlockId;
        this.surfaceBlockType = surfaceBlockType;
        this.layer = layer;
        this.skip = skip;
        this.schedule = schedule;
        this.blockType = blockType;
        this.overlap = overlap;
        this.clip = clip;
        this.kind = kind;
        this.replace = replace;
        this.fluids = fluids;
        this.radius = radius;
        this.thickness = thickness;
        this.yOffset = yOffset;
        this.depth = depth;
        this.height = height;
        this.length = length;
        this.blockId = blockId;
    }

    public Schedule schedule() {
        return this.schedule;
    }

    public byte layer() {
        return this.layer;
    }

    public int skip() {
        return this.skip;
    }

    public int stage() {
        return this.schedule.stage();
    }

    public byte kind() {
        return this.kind;
    }

    public byte replace() {
        return this.replace;
    }

    public byte overlap() {
        return this.overlap;
    }

    public byte clip() {
        return this.clip;
    }

    public Value radius() {
        return this.radius;
    }

    @Nullable
    public Value height() {
        return this.height;
    }

    @Nullable
    public Value length() {
        return this.length;
    }

    public int yOffset() {
        return this.yOffset;
    }

    public int depth() {
        return this.depth;
    }

    public int floor() {
        return this.floor;
    }

    public int blockId() {
        return this.blockId;
    }

    /**
     * Block ids when {@code Block} is a choice of states (file order), indexed by {@link #state}; null for
     * nearly every figure. Resolved at compile, chosen once at spawn ({@code Structure.blocks}).
     */
    @Nullable
    private int[] states;

    /** Index into {@link #states}, evaluated once at spawn. */
    @Nullable
    private Value state;

    /** Set by the compiler before the figure is shared; nothing else may call it. */
    void palette(@Nullable int[] states, @Nullable Value state)
    {
        this.states = states;
        this.state = state;
    }

    public boolean picksBlock() {
        return this.states != null && this.state != null;
    }

    @Nullable
    public int[] states() {
        return this.states;
    }

    @Nullable
    public Value state() {
        return this.state;
    }

    public byte fluids() {
        return this.fluids;
    }

    /** False for a drain-only figure. */
    public boolean writes() {
        return this.blockId != NO_BLOCK;
    }

    public boolean resurfaces() {
        return this.surfaceBlockId != NO_BLOCK;
    }

    public int surfaceBlockId() {
        return this.surfaceBlockId;
    }

    @Nullable
    public BlockType surfaceBlockType() {
        return this.surfaceBlockType;
    }

    @Nullable
    public BlockType blockType() {
        return this.blockType;
    }

    /** Band thickness when the file did not say: 1, 2 or 3 blocks, scaled with radius. */
    public int thicknessFor(float radius)
    {
        if (this.thickness > 0) return this.thickness;
        if (radius >= 24.0f) return 3;
        return radius >= 12.0f ? 2 : 1;
    }

    /** Half-width of the cube a walk scans, in blocks. Covers the height too, so tall figures are not sheared. */
    public int extent(float radius, float height, float length, boolean diagonal)
    {
        float reach = radius;
        if (usesHeight())
        {
            // At a diagonal octant the farthest point is the corner; quarter turns only swap axes.
            float footprint = diagonal
                ? (float) Math.sqrt(radius * radius + length * length) : Math.max(radius, length);
            reach = Math.max(footprint, height);
        }
        return (int) Math.ceil(reach) + thicknessFor(radius) + 1;
    }

    public boolean usesHeight() {
        return this.kind == BOX || this.kind == CUBE;
    }

    /**
     * Whether an offset from the centre (in the figure's frame) is part of this figure. Floats because
     * diagonal octants are sampled, not permuted, and the fraction decides which side of a thin wall a
     * block falls on.
     */
    public boolean contains(float dx, float dy, float dz, float radius, float height, float length)
    {
        // Radius <= 0 switches a round figure off; otherwise its centre would still count.
        if (radius <= 0.0f && !usesHeight()) return false;

        if (this.floor != NO_FLOOR && dy < this.floor) return false;

        if (this.clip == CLIP_SPHERE && dx * dx + dy * dy + dz * dz > radius * radius) return false;

        int band = thicknessFor(radius);

        return switch (this.kind)
        {
            case FILL -> dx * dx + dy * dy + dz * dz <= radius * radius;

            case DISK ->
            {
                float below = -dy + this.yOffset;
                yield below >= 0.0f && below < this.depth && dx * dx + dz * dz <= radius * radius;
            }

            case CUBE -> Math.abs(dx) <= radius && Math.abs(dz) <= length && Math.abs(dy) <= height;

            case BOX ->
            {
                float ax = Math.abs(dx);
                float az = Math.abs(dz);
                float ay = Math.abs(dy);
                if (ax > radius || az > length || ay > height) yield false;
                // Within a band of any face.
                yield ax > radius - band || az > length - band || ay > height - band;
            }

            default ->
            {
                double distanceSq = dx * dx + dy * dy + dz * dz;
                double inner = radius - band;
                yield distanceSq <= radius * radius && distanceSq >= inner * inner;
            }
        };
    }

    public static String nameOf(byte kind)
    {
        return switch (kind)
        {
            case FILL -> "Fill";
            case DISK -> "Disk";
            case BOX -> "Box";
            case CUBE -> "Cube";
            default -> "Shell";
        };
    }
}
