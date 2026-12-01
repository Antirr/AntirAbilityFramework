package me.antir.abilityframework.builtin.ability.data.constructEntity.structure;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * Set dressing laid inside a structure (a generated shape, a pasted prefab, or its own figure list),
 * written into its own ledger layer.
 *
 * <ul>
 * <li>Generators and prefabs produce position lists, which a {@link Figure} (a formula walked by one
 *     integer cursor) cannot hold.</li>
 * <li>The layer is what matters: a decoration's row sits on top of the structure's at the same
 *     position, so a theme can be lifted and re-laid while the dome stands (clash re-bake).</li>
 * <li>{@link #FIGURES} lets a formula shape get its own layer or stage without becoming a generator.</li>
 * </ul>
 */
public final class Decoration
{
    /** A registered generator by id ({@code Island}, {@code Shrine}, ...). */
    public static final byte GENERATE = 0;

    public static final byte PREFAB = 1;

    /** An inline figure list, written into this decoration's layer. */
    public static final byte FIGURES = 2;

    private final byte source;

    /** Generator id or prefab path; empty for {@link #FIGURES}. */
    private final String reference;

    /** {@link #FIGURES} only. */
    private final Figure[] figures;

    private final byte layer;
    private final Schedule schedule;
    private final byte anchor;

    /** {@link Anchor#FIGURE} only: which figure's frame this reads. -1 for none. */
    private final int figureIndex;

    private final int backOffset;
    private final int offsetX;
    private final int offsetY;
    private final int offsetZ;

    /** Layers this declines to write over; see {@link Layers}. */
    private final int skip;

    private final byte replace;
    private final byte fluids;

    /** Free numbers in the generator's own vocabulary. */
    private final Map<String, Float> params;

    /** Block ids by role, resolved at compile so a misspelling is a load error. */
    private final Map<String, Integer> blocks;

    public Decoration(byte source, String reference, Figure[] figures, byte layer, Schedule schedule,
                      byte anchor, int figureIndex, int backOffset, int offsetX, int offsetY,
                      int offsetZ, int skip, byte replace, byte fluids, Map<String, Float> params,
                      Map<String, Integer> blocks)
    {
        this.source = source;
        this.reference = reference;
        this.figures = figures;
        this.layer = layer;
        this.schedule = schedule;
        this.anchor = anchor;
        this.figureIndex = figureIndex;
        this.backOffset = backOffset;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        this.offsetZ = offsetZ;
        this.skip = skip;
        this.replace = replace;
        this.fluids = fluids;
        this.params = params;
        this.blocks = blocks;
    }

    public byte source() {
        return this.source;
    }

    public String reference() {
        return this.reference;
    }

    public Figure[] figures() {
        return this.figures;
    }

    public byte layer() {
        return this.layer;
    }

    public Schedule schedule() {
        return this.schedule;
    }

    public int stage() {
        return this.schedule.stage();
    }

    public byte anchor() {
        return this.anchor;
    }

    public int figureIndex() {
        return this.figureIndex;
    }

    public int backOffset() {
        return this.backOffset;
    }

    public int offsetX() {
        return this.offsetX;
    }

    public int offsetY() {
        return this.offsetY;
    }

    public int offsetZ() {
        return this.offsetZ;
    }

    public int skip() {
        return this.skip;
    }

    public byte replace() {
        return this.replace;
    }

    public byte fluids() {
        return this.fluids;
    }

    public float param(String name, float fallback)
    {
        Float value = this.params.get(name);
        return value != null ? value : fallback;
    }

    /** -1 when the role is absent. */
    public int block(String role)
    {
        Integer id = this.blocks.get(role);
        return id != null ? id : -1;
    }

    public boolean hasBlock(String role) {
        return this.blocks.containsKey(role);
    }

    @Nullable
    public String describe()
    {
        return switch (this.source)
        {
            case PREFAB -> "Prefab " + this.reference;
            case FIGURES -> "Figures[" + this.figures.length + "]";
            default -> "Generate " + this.reference;
        };
    }
}
