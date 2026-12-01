package me.antir.abilityframework.builtin.ability.data.query;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import javax.annotation.Nullable;

/**
 * What one sweep found: a snapshot, not a live view. Results outlive their tick (a wind-up's query is
 * consumed on release), so entities are revalidated on read ({@link #entity}). Reused, not reallocated.
 *
 * <p>Entities may carry a hit point (flat doubles, NaN x when the source did not know, e.g. spheres);
 * consumers without one fall back to the entity ({@code Placement}'s {@code Hit}).
 */
public final class QueryResult
{
    /** In source order. */
    private final ObjectArrayList<Ref<EntityStore>> entities = new ObjectArrayList<>();

    /** x,y,z triples parallel to {@link #entities}; NaN x means unknown. */
    private final DoubleArrayList hits = new DoubleArrayList();

    /** x,y,z triples (unpacked, so no world bound is assumed). */
    private final IntArrayList blocks = new IntArrayList();

    /** Interned ids from the source. */
    private final IntArrayList members = new IntArrayList();

    /** Bitmask of kinds held; what {@code Take} is checked against. */
    private int kinds;

    /** Sweep origin (NaN x when unknown), so a budgeted consumer can pick the nearest subset. */
    private double originX = Double.NaN;
    private double originY;
    private double originZ;

    /**
     * The shape's outer radius as stated by the source (not measured from results, which would depend on
     * terrain). Zero means unknown, and consumers then apply no falloff.
     */
    private double range;

    public void clear()
    {
        this.entities.clear();
        this.hits.clear();
        this.blocks.clear();
        this.members.clear();
        this.kinds = 0;
        this.originX = Double.NaN;
        this.range = 0.0;
    }

    public void origin(double x, double y, double z)
    {
        this.originX = x;
        this.originY = y;
        this.originZ = z;
    }

    public boolean hasOrigin() {
        return !Double.isNaN(this.originX);
    }

    public double originX() {
        return this.originX;
    }

    public double originY() {
        return this.originY;
    }

    public double originZ() {
        return this.originZ;
    }

    public void range(double range) {
        this.range = range > 0.0 ? range : 0.0;
    }

    /** 0 when the source did not say. */
    public double range() {
        return this.range;
    }

    // ======================== FILLING ========================
    public void add(Ref<EntityStore> entity) {
        add(entity, Double.NaN, 0.0, 0.0);
    }

    /** NaN {@code hitX} means no strike point. */
    public void add(Ref<EntityStore> entity, double hitX, double hitY, double hitZ)
    {
        this.entities.add(entity);
        this.hits.add(hitX);
        this.hits.add(hitY);
        this.hits.add(hitZ);
        this.kinds |= QueryKind.ENTITY.bit();
    }

    public void add(int x, int y, int z)
    {
        this.blocks.add(x);
        this.blocks.add(y);
        this.blocks.add(z);
        this.kinds |= QueryKind.BLOCK.bit();
    }

    public void addMember(int id)
    {
        this.members.add(id);
        this.kinds |= QueryKind.MEMBER.bit();
    }

    // ======================== READING ========================
    public int size(QueryKind kind)
    {
        return switch (kind)
        {
            case ENTITY -> this.entities.size();
            case BLOCK -> this.blocks.size() / 3;
            case MEMBER -> this.members.size();
        };
    }

    /** Across every kind. */
    public int total() {
        return this.entities.size() + this.blocks.size() / 3 + this.members.size();
    }

    /** Whether this kind was collected, even if it has since gone stale. */
    public boolean has(QueryKind kind) {
        return (this.kinds & kind.bit()) != 0;
    }

    public int kinds() {
        return this.kinds;
    }

    /** Null if the entity has gone invalid since the sweep. */
    @Nullable
    public Ref<EntityStore> entity(int index)
    {
        Ref<EntityStore> ref = this.entities.get(index);
        return ref != null && ref.isValid() ? ref : null;
    }

    public boolean hasHit(int index) {
        return !Double.isNaN(this.hits.getDouble(index * 3));
    }

    public double hitX(int index) {
        return this.hits.getDouble(index * 3);
    }

    public double hitY(int index) {
        return this.hits.getDouble(index * 3 + 1);
    }

    public double hitZ(int index) {
        return this.hits.getDouble(index * 3 + 2);
    }

    public int blockX(int index) {
        return this.blocks.getInt(index * 3);
    }

    public int blockY(int index) {
        return this.blocks.getInt(index * 3 + 1);
    }

    public int blockZ(int index) {
        return this.blocks.getInt(index * 3 + 2);
    }

    public int member(int index) {
        return this.members.getInt(index);
    }

    /** The only kind present, or null when zero or several (what a bare loop resolves). */
    @Nullable
    public QueryKind soleKind()
    {
        QueryKind found = null;
        for (QueryKind kind : QueryKind.VALUES)
        {
            if (!has(kind)) continue;
            if (found != null) return null;
            found = kind;
        }
        return found;
    }
}
