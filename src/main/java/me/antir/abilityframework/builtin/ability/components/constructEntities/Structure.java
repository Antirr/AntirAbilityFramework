package me.antir.abilityframework.builtin.ability.components.constructEntities;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.world.BlockLedger;
import me.antir.abilityframework.builtin.ability.data.world.BlockPlan;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Figure;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Schedule;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureDefs;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * The blocks an entity has written into the world, and how far through writing them it is. Separate
 * from {@link Area}: a dome is both, a cage or an aura only one.
 *
 * <p>The walk is resumable from a stage and one cursor per figure: scan order is a pure function of
 * the figure's extent, so no position list is stored.
 *
 * <p>Restart policy ({@code Restore}); all modes save the same header (def, centre, extents):
 * <ul>
 * <li>{@code OnEnd}: comes back and collapses at once, restoring from the ledger if it was small
 *     enough to save, otherwise razing what it wrote (exact only where it replaced air).</li>
 * <li>{@code Saved}: comes back standing with its ledger, still undoable. Past the ledger size
 *     ceiling it is reported and degraded.</li>
 * <li>{@code Never}: comes back standing with no ledger.</li>
 * </ul>
 */
public final class Structure implements Component<EntityStore>
{
    public static final BuilderCodec<Structure> CODEC;

    /** Writing the figures out. */
    public static final byte BUILDING = 0;
    /** Written, standing, doing nothing. */
    public static final byte HELD = 1;
    /** Giving the world back. */
    public static final byte CLEARING = 2;
    /** Finished, in whichever direction. */
    public static final byte DONE = 3;

    /**
     * Taking itself down by re-walking its figures (no ledger to give back). A saved phase, so a
     * half-razed structure resumes razing after a load. Exact only where the figure replaced air.
     */
    public static final byte RAZING = 4;

    public int def;

    public byte phase = BUILDING;

    /** Whether {@code OnBuilt} has fired. Saved, so a standing structure does not re-fire it on load. */
    public boolean built;

    /** The lowest unfinished stage; rows sharing a stage build concurrently. See {@link Schedule}. */
    public int stage;

    /**
     * Each figure's position in its own bounding-box scan. Not persisted; a structure loaded mid-build
     * arrives short and is rewound.
     */
    public int[] cursors = new int[0];

    /** Resolved extents, one per figure, stamped at spawn. */
    public float[] radii = new float[0];

    /** Resolved heights, one per figure; a figure that reads none carries its radius here. */
    public float[] heights = new float[0];

    /** Resolved second horizontal extents, one per figure; defaults to the radius. */
    public float[] lengths = new float[0];

    /**
     * Block each figure writes, resolved once at spawn for figures that pick from a {@code States}
     * palette (so one definition can build in different colours). Empty means ask the figure.
     */
    public int[] blocks = new int[0];

    /**
     * A runtime-computed shape replacing the definition's figures while set (see {@link BlockPlan}).
     * Transient: derived from live state, so its computer must recompute it or the structure gives
     * its blocks back.
     */
    @Nullable
    public transient BlockPlan plan;

    /** How far the build has got through {@link #plan}. */
    public transient int planCursor;

    /** Diagnostic: positions of the plan that actually took a block. */
    public transient int planWritten;

    /**
     * Each decoration's generated plan, null until its stage opens (its anchor may need ground a
     * figure has not laid yet). Transient; finished decorations live in the ledger.
     */
    @Nullable
    public transient BlockPlan[] decorPlans;

    /** How far into its own plan each decoration has been written. */
    public transient int[] decorCursors = new int[0];

    /** Positions to write per tick while building; recomputed when the phase turns. */
    public int perTick = Integer.MAX_VALUE;

    /** Rows to give back per tick while clearing, from ClearSeconds. */
    public int clearPerTick = Integer.MAX_VALUE;

    /** Diagnostic: blocks written per figure, logged by {@code StructureSystems} as each finishes. */
    public transient int[] written = new int[0];

    /** Collapse duration, stamped at spawn (the params may be gone by the time it collapses). */
    public float clearSeconds;

    /**
     * Came back from disk and not yet seen; the first tick decides (e.g. {@code OnEnd} collapses).
     * Decode cannot, having no world or tick.
     */
    public transient boolean loaded;

    /** The world coordinates the figures are centred on, fixed when the build starts. */
    public int centreX;
    public int centreY;
    public int centreZ;

    /** Set once the centre has been taken, so a moving construct cannot drag its own dome. */
    public boolean anchored;

    /**
     * Eighth turns about Y (0..7) from the caster's look at spawn; persisted so a resumed build writes
     * the same shape. Even values are exact quarter turns; odd ones are sampled diagonals. See
     * {@code Orientation}.
     */
    public byte octant;

    /** Formation advance direction ({@code Orientation} axis code); a raze must decode cursors the same way. */
    public byte sweep;

    /** What was here before; filled while writing, spent when giving back. */
    public BlockLedger ledger = new BlockLedger();

    public static ComponentType<EntityStore, Structure> getComponentType() {
        return AbilityModule.get().getStructureComponentType();
    }

    @Nullable
    public StructureDefinition definition() {
        return StructureDefs.byId(this.def);
    }

    public float radius(int index) {
        return index >= 0 && index < this.radii.length ? this.radii[index] : 0.0f;
    }

    public float height(int index) {
        return index >= 0 && index < this.heights.length ? this.heights[index] : radius(index);
    }

    public float length(int index) {
        return index >= 0 && index < this.lengths.length ? this.lengths[index] : radius(index);
    }

    /** The stamped block, or (the normal case) the block the figure's file names. */
    public int block(int index, @Nullable Figure figure)
    {
        int stamped = index >= 0 && index < this.blocks.length ? this.blocks[index] : Figure.NO_BLOCK;
        if (stamped != Figure.NO_BLOCK) return stamped;
        return figure != null ? figure.blockId() : Figure.NO_BLOCK;
    }

    public void rewind()
    {
        this.stage = 0;
        Arrays.fill(this.cursors, 0);
        Arrays.fill(this.written, 0);
        Arrays.fill(this.decorCursors, 0);
        this.decorPlans = null;
    }

    /** Sizes the per-row arrays on the first writing tick; also repairs a structure loaded mid-build. */
    public void sizeWalk(int figures, int decorations)
    {
        if (this.cursors.length != figures) this.cursors = new int[figures];
        if (this.written.length != figures) this.written = new int[figures];
        if (this.decorCursors.length != decorations) this.decorCursors = new int[decorations];
        if (this.decorPlans == null || this.decorPlans.length != decorations)
            this.decorPlans = new BlockPlan[decorations];
    }

    /** Null while not yet generated. */
    @Nullable
    public BlockPlan decorPlan(int index)
    {
        BlockPlan[] plans = this.decorPlans;
        return plans != null && index >= 0 && index < plans.length ? plans[index] : null;
    }

    /** Safe against a short array. */
    public int cursor(int figure) {
        return figure >= 0 && figure < this.cursors.length ? this.cursors[figure] : 0;
    }

    /** A clone is a second structure elsewhere: it must not inherit the ledger. */
    @Override
    public Component<EntityStore> clone()
    {
        Structure copy = new Structure();
        copy.def = this.def;
        copy.radii = this.radii.clone();
        copy.heights = this.heights.clone();
        copy.lengths = this.lengths.clone();
        copy.blocks = this.blocks.clone();
        copy.clearSeconds = this.clearSeconds;
        return copy;
    }

    /**
     * The save path: everything, ledger included (the engine serializes through this, not
     * {@link #clone()}). Ledger arrays are shared; see {@link BlockLedger#snapshot()}.
     */
    @Override
    public Component<EntityStore> cloneSerializable()
    {
        Structure copy = new Structure();
        copy.def = this.def;
        copy.phase = this.phase;
        copy.built = this.built;
        copy.stage = this.stage;
        copy.cursors = this.cursors.clone();
        copy.radii = this.radii.clone();
        copy.heights = this.heights.clone();
        copy.lengths = this.lengths.clone();
        copy.blocks = this.blocks.clone();
        copy.perTick = this.perTick;
        copy.clearPerTick = this.clearPerTick;
        copy.clearSeconds = this.clearSeconds;
        copy.centreX = this.centreX;
        copy.centreY = this.centreY;
        copy.centreZ = this.centreZ;
        copy.anchored = this.anchored;
        copy.octant = this.octant;
        copy.sweep = this.sweep;
        copy.ledger = this.ledger.snapshot();
        return copy;
    }

    // ======================== PERSISTENCE ========================
    private String savedDef() {
        return StructureDefs.nameOf(this.def);
    }

    private void setSavedDef(@Nullable String value) {
        this.def = value == null || value.isEmpty() ? 0 : StructureDefs.NAMES.intern(value);
    }

    /**
     * Whether the ledger is small enough to save, sealing it if so. The size test runs at encode since
     * the row count is only known after writing. A too-large {@code Saved} structure is then collapsed on load.
     */
    private boolean sealForSave()
    {
        StructureDefinition definition = definition();
        if (definition == null || !definition.savesLedger(this.ledger.rows())) return false;
        this.ledger.seal();
        return true;
    }

    /** Null when the ledger is too large to save. */
    @Nullable
    private long[] savedPositions() {
        return sealForSave() ? this.ledger.savedPositions() : null;
    }

    private void setSavedPositions(@Nullable long[] value) {
        this.decodedPositions = value;
    }

    @Nullable
    private long[] savedRows() {
        return sealForSave() ? this.ledger.savedRows() : null;
    }

    private void setSavedRows(@Nullable long[] value) {
        this.decodedRows = value;
    }

    /** Null when nothing was drained; see {@link BlockLedger#savedFluids()}. */
    @Nullable
    private int[] savedFluids() {
        return sealForSave() ? this.ledger.savedFluids() : null;
    }

    private void setSavedFluids(@Nullable int[] value) {
        this.decodedFluids = value;
    }

    /** Null when nothing was decorated; otherwise required, since the layer orders the restore. */
    @Nullable
    private byte[] savedLayers() {
        return sealForSave() ? this.ledger.savedLayers() : null;
    }

    private void setSavedLayers(@Nullable byte[] value) {
        this.decodedLayers = value;
    }

    private transient long[] decodedPositions;
    private transient long[] decodedRows;
    private transient int[] decodedFluids;
    private transient byte[] decodedLayers;

    private void afterDecode()
    {
        if (this.decodedPositions != null && this.decodedRows != null)
        {
            this.ledger.restoreSaved(this.decodedPositions, this.decodedRows, this.decodedFluids,
                this.decodedLayers);
        }

        this.decodedPositions = null;
        this.decodedRows = null;
        this.decodedFluids = null;
        this.decodedLayers = null;
        this.loaded = true;
        this.anchored = true;
    }

    static
    {
        CODEC = BuilderCodec.builder(Structure.class, Structure::new)
            .append(new KeyedCodec<>("Def", Codec.STRING), Structure::setSavedDef, Structure::savedDef)
            .documentation("Which structure definition this is, by name.").add()
            .<Integer>append(new KeyedCodec<>("Phase", Codec.INTEGER),
                (s, v) -> s.phase = v != null ? v.byteValue() : BUILDING, s -> (int) s.phase)
            .documentation("0 building, 1 held, 2 clearing, 3 done, 4 razing.").add()
            .append(new KeyedCodec<>("Built", Codec.BOOLEAN),
                (s, v) -> s.built = v != null && v, s -> s.built ? Boolean.TRUE : null)
            .documentation("Whether the construct's OnBuilt has fired; omitted while it is still building.").add()
            .append(new KeyedCodec<>("X", Codec.INTEGER), (s, v) -> s.centreX = v != null ? v : 0, s -> s.centreX).add()
            .append(new KeyedCodec<>("Y", Codec.INTEGER), (s, v) -> s.centreY = v != null ? v : 0, s -> s.centreY).add()
            .append(new KeyedCodec<>("Z", Codec.INTEGER), (s, v) -> s.centreZ = v != null ? v : 0, s -> s.centreZ).add()
            .append(new KeyedCodec<>("Radii", Codec.FLOAT_ARRAY),
                (s, v) -> s.radii = v != null ? v : new float[0], s -> s.radii.length == 0 ? null : s.radii)
            .documentation("The extents it was stamped with, one per figure.").add()
            .append(new KeyedCodec<>("Heights", Codec.FLOAT_ARRAY),
                (s, v) -> s.heights = v != null ? v : new float[0], s -> s.heights.length == 0 ? null : s.heights).add()
            .append(new KeyedCodec<>("Lengths", Codec.FLOAT_ARRAY),
                (s, v) -> s.lengths = v != null ? v : new float[0], s -> s.lengths.length == 0 ? null : s.lengths)
            .documentation("Second horizontal extent per figure; a box that is longer than it is wide.").add()
            .append(new KeyedCodec<>("Blocks", Codec.INT_ARRAY),
                (s, v) -> s.blocks = v != null ? v : new int[0], s -> s.blocks.length == 0 ? null : s.blocks)
            .documentation("The block each figure was stamped to write, for a figure that picks one; empty when every figure writes the block its file names.").add()
            .append(new KeyedCodec<>("ClearSeconds", Codec.FLOAT),
                (s, v) -> s.clearSeconds = v != null ? v : 0.0f, s -> s.clearSeconds == 0.0f ? null : s.clearSeconds).add()
            .<Integer>append(new KeyedCodec<>("Octant", Codec.INTEGER),
                (s, v) -> s.octant = v != null ? v.byteValue() : 0, s -> s.octant == 0 ? null : (int) s.octant)
            .documentation("Eighth turns about Y between the figures as written and as built.").add()
            .<Integer>append(new KeyedCodec<>("Sweep", Codec.INTEGER),
                (s, v) -> s.sweep = v != null ? v.byteValue() : 0, s -> s.sweep == 0 ? null : (int) s.sweep)
            .documentation("Which way the formation advances, as an Orientation axis code.").add()
            .append(new KeyedCodec<>("Ledger", Codec.LONG_ARRAY), Structure::setSavedPositions, Structure::savedPositions)
            .documentation("Positions this wrote; omitted when the structure is too big to be worth saving.").add()
            .append(new KeyedCodec<>("Prior", Codec.LONG_ARRAY), Structure::setSavedRows, Structure::savedRows)
            .documentation("What was at each of those positions, and what replaced it.").add()
            .append(new KeyedCodec<>("Fluids", Codec.INT_ARRAY), Structure::setSavedFluids, Structure::savedFluids)
            .documentation("The fluid this structure drained at each position, offset by one;"
                + " zero where it left the water alone. Absent when it drained nothing.").add()
            .append(new KeyedCodec<>("Layers", Codec.BYTE_ARRAY), Structure::setSavedLayers, Structure::savedLayers)
            .documentation("Which layer each row belongs to — 0 for figures, higher for decorations."
                + " Absent when the structure decorated nothing.").add()
            .afterDecode(Structure::afterDecode)
            .build();
    }
}
