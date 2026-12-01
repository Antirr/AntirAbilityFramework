package me.antir.abilityframework.builtin.ability.data.constructEntity.structure;

import me.antir.abilityframework.builtin.ability.data.values.Value;

/**
 * One compiled structure: the figures to write, how long writing takes, and whether the world gets
 * put back afterwards. An immutable flyweight, separate from {@code AreaDefinition} (a cage has no
 * occupancy, an aura has no blocks).
 */
public final class StructureDefinition
{
    /**
     * Default: restore when the construct ends, and never outlive a restart (undone at load). The ledger
     * is saved when small enough; otherwise load falls back to clearing, which is lossy over terrain.
     */
    public static final byte RESTORE_ON_END = 0;

    /**
     * Restore when it ends and survive restarts until then. Requires the ledger to fit
     * {@link #MAX_SAVED_ROWS}; otherwise reported and degraded to {@link #RESTORE_ON_END}.
     */
    public static final byte RESTORE_SAVED = 1;

    /**
     * Keep the blocks. No ledger is ever captured (most of a large build's cost), and the component is
     * dropped once writing finishes.
     */
    public static final byte RESTORE_NEVER = 2;

    /** Max ledger rows written into a save (a few hundred KB). */
    public static final int MAX_SAVED_ROWS = 8192;

    /**
     * Default {@code ClearSweep}: come down the way it went up. Negative so it shares a byte with the
     * non-negative {@link Orientation} codes; any other value stored is the code itself.
     */
    public static final byte CLEAR_MATCH = -1;

    public static final byte CLEAR_REVERSE = -2;

    private final String name;
    private final int id;

    private final Figure[] figures;

    /** 0 writes it all in one tick. */
    private final Value buildSeconds;

    /** 0 gives it all back at once. */
    private final Value clearSeconds;

    private final byte restore;

    /** Refuse positions with a block component entity (chests): no ledger can restore their contents. */
    private final boolean protectContainers;

    /** Figures turn toward whoever raised this (off by default). */
    private final boolean faceCaster;

    /** Formation advances along the caster's aim instead of {@code +Z}; write order only. */
    private final boolean sweepAim;

    /**
     * {@link #CLEAR_MATCH}, {@link #CLEAR_REVERSE}, or an absolute {@link Orientation} code. Needed
     * because a teardown's ledger is sorted for the chunk writer, not in any wavefront order.
     */
    private final byte clearSweep;

    /** Decided by the restore policy; see {@link #claims()}. */
    public static final byte CLAIM_AUTO = 0;
    public static final byte CLAIM_ALWAYS = 1;
    public static final byte CLAIM_NEVER = 2;

    private final byte claim;

    /** One past the highest stage declared by any figure or decoration. */
    private final int stageCount;

    private final Decoration[] decorations;

    /** Where each decoration's inline figures start in the flat extent arrays. */
    private final int[] decorFigureBase;

    private final int extentSlots;

    public StructureDefinition(String name, int id, Figure[] figures, Decoration[] decorations,
                               Value buildSeconds, Value clearSeconds, byte restore,
                               boolean protectContainers, boolean faceCaster, boolean sweepAim,
                               byte clearSweep, byte claim)
    {
        this.claim = claim;
        this.decorations = decorations;

        this.decorFigureBase = new int[decorations.length];
        int slots = figures.length;
        for (int i = 0; i < decorations.length; i++)
        {
            this.decorFigureBase[i] = slots;
            slots += decorations[i].figures().length;
        }
        this.extentSlots = slots;

        // Figures and decorations share one schedule.
        int stages = 0;
        for (Figure figure : figures) stages = Math.max(stages, figure.stage() + 1);
        for (Decoration decoration : decorations) stages = Math.max(stages, decoration.stage() + 1);
        this.stageCount = stages;

        this.name = name;
        this.id = id;
        this.figures = figures;
        this.buildSeconds = buildSeconds;
        this.clearSeconds = clearSeconds;
        this.restore = restore;
        this.protectContainers = protectContainers;
        this.faceCaster = faceCaster;
        this.sweepAim = sweepAim;
        this.clearSweep = clearSweep;
    }

    public String name() {
        return this.name;
    }

    public int id() {
        return this.id;
    }

    public Figure[] figures() {
        return this.figures;
    }

    public int figureCount() {
        return this.figures.length;
    }

    public int stageCount() {
        return this.stageCount;
    }

    /**
     * Where one decoration's inline figures begin in the component's flat extent arrays. All extents are
     * resolved in one pass at spawn, since the cast is gone by the time a decoration generates.
     */
    public int decorFigureBase(int decoration) {
        return this.decorFigureBase[decoration];
    }

    public int extentSlots() {
        return this.extentSlots;
    }

    public Decoration[] decorations() {
        return this.decorations;
    }

    public int decorationCount() {
        return this.decorations.length;
    }

    public Decoration decoration(int index) {
        return this.decorations[index];
    }

    public Figure figure(int index) {
        return this.figures[index];
    }

    public Value buildSeconds() {
        return this.buildSeconds;
    }

    public Value clearSeconds() {
        return this.clearSeconds;
    }

    public byte restore() {
        return this.restore;
    }

    public boolean protectContainers() {
        return this.protectContainers;
    }

    public boolean facesCaster() {
        return this.faceCaster;
    }

    public boolean sweepsAim() {
        return this.sweepAim;
    }

    /** The collapse's {@link Orientation} code from the (persisted) build sweep. */
    public byte clearSweep(byte built)
    {
        return switch (this.clearSweep)
        {
            case CLEAR_MATCH -> built;
            case CLEAR_REVERSE -> Orientation.reverse(built);
            default -> this.clearSweep;
        };
    }

    /** Whether a ledger is worth keeping. */
    public boolean restores() {
        return this.restore != RESTORE_NEVER;
    }

    /**
     * Whether the written positions are unbreakable by anything until the structure lets go
     * ({@code BlockClaims}). Default: only {@code OnEnd} structures, which must hand every position back
     * intact; {@code Saved}/{@code Never} have given their blocks to the world.
     */
    public boolean claims()
    {
        if (this.claim == CLAIM_ALWAYS) return true;
        if (this.claim == CLAIM_NEVER) return false;
        return this.restore == RESTORE_ON_END;
    }

    public boolean survivesRestart() {
        return this.restore != RESTORE_ON_END || this.persistsOnCarrier;
    }

    public boolean savesLedger(int rows) {
        return restores() && rows > 0 && rows <= this.savedRowLimit;
    }

    /**
     * Its carrier is saved and comes back (an ability7 {@code Persist} entity): the structure stands through a load
     * whatever its {@code Restore}, its ledger is saved up to {@code rowLimit} rows, and one that comes back with no
     * ledger (a clash donor whose rows went to the merge host) stands rather than razing what its figures wrote.
     */
    public void persistOnCarrier(int rowLimit)
    {
        this.persistsOnCarrier = true;
        this.savedRowLimit = Math.max(MAX_SAVED_ROWS, rowLimit);
    }

    public boolean persistsOnCarrier() {
        return this.persistsOnCarrier;
    }

    private boolean persistsOnCarrier;
    private int savedRowLimit = MAX_SAVED_ROWS;

    @Override
    public String toString() {
        return "StructureDefinition{" + this.name + ", " + this.figures.length + " figures}";
    }
}
