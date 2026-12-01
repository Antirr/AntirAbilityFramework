package me.antir.abilityframework.builtin.ability.data.query;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.query.sources.Bounds;
import me.antir.abilityframework.builtin.ability.data.query.sources.Sight;

import javax.annotation.Nullable;

/**
 * What a source offers its candidates to: filter, cap, sight test and result in one handle.
 *
 * <ul>
 * <li>Cheap first: sources ask {@link #wants} and {@link #full} before working; {@link #offer} then runs
 *     the authored predicate, and only a passing candidate pays for the line-of-sight walk.</li>
 * <li>An authored order suspends the early exit: {@link #full} stays false, candidates accumulate in a
 *     bounded {@link Ranked} buffer, and {@link #finish} drains it. Sources need not know.</li>
 * </ul>
 */
public final class QueryCollector
{
    private final AbilityContext ctx;
    private final QueryResult out;
    /** Indexed by {@link QueryKind#ordinal}; null where a kind is not collected. */
    private final QueryCollect[] collect;
    private final int[] taken = new int[QueryKind.VALUES.length];

    /** Kinds an {@code Until} has stopped; reads as full everywhere. */
    private final boolean[] stopped = new boolean[QueryKind.VALUES.length];

    /**
     * Debug tally of where offered candidates went: filtered ({@code Where}/{@code Unless}/drops/reach),
     * blind (line of sight), capped ({@code Limit} met). Always counted so any sweep can be explained.
     */
    private int offered;
    private int filtered;
    private int blind;
    private int capped;
    /** {@code Limit} resolved once per sweep. */
    private final int[] caps = new int[QueryKind.VALUES.length];

    /** Source already stops at terrain; see {@link IQuerySource#resolvesOcclusion}. */
    private final boolean sourceOccludes;

    /** Sight and distance ordering both measure from here. */
    private boolean hasOrigin;
    private double originX;
    private double originY;
    private double originZ;

    /** Reused per candidate. */
    private final Bounds bounds = new Bounds();

    /** Built only when an order is authored. */
    @Nullable
    private Ranked ordered;

    /** Resolved lazily once per sweep. */
    @Nullable
    private Sight.Solidity terrain;

    public QueryCollector(AbilityContext ctx, QueryResult out, QueryCollect[] collect, boolean sourceOccludes)
    {
        this.ctx = ctx;
        this.out = out;
        this.collect = collect;
        this.sourceOccludes = sourceOccludes;

        for (int i = 0; i < this.caps.length; i++)
            this.caps[i] = collect[i] == null ? 0 : collect[i].limit(ctx);
    }

    private Sight.Solidity terrain()
    {
        if (this.terrain == null) this.terrain = Sight.of(this.ctx.world());
        return this.terrain;
    }

    public AbilityContext context() {
        return this.ctx;
    }

    /**
     * Where the sweep started. Every world source should set it before offering; without it there is no
     * sight test or distance ordering.
     */
    public void origin(double x, double y, double z)
    {
        this.originX = x;
        this.originY = y;
        this.originZ = z;
        this.hasOrigin = true;
        this.out.origin(x, y, z);
    }

    /**
     * The shape's outer radius, for distance falloffs. Must come from the source: a radius measured from
     * results would depend on terrain.
     */
    public void range(double range) {
        this.out.range(range);
    }

    /** Whether this kind is collected and not yet full. Ask before harvesting. */
    public boolean wants(QueryKind kind) {
        return this.collect[kind.ordinal()] != null && !full(kind);
    }

    /** Whether this kind's cap is met (or an {@code Until} fired). Always false while an order is in effect. */
    public boolean full(QueryKind kind)
    {
        if (this.stopped[kind.ordinal()]) return true;
        if (ordering(kind)) return false;

        int cap = this.caps[kind.ordinal()];
        return cap > 0 && this.taken[kind.ordinal()] >= cap;
    }

    private boolean ordering(QueryKind kind)
    {
        QueryCollect rules = this.collect[kind.ordinal()];
        return rules != null && rules.order().sorts() && this.hasOrigin;
    }

    // ======================== OFFERING ========================
    /** An entity with no known strike point (area sweeps). */
    public boolean offer(@Nullable Ref<EntityStore> entity) {
        return offer(entity, Double.NaN, 0.0, 0.0);
    }

    /**
     * Offers an entity, taking it if wanted, passing and visible. The predicate runs with the candidate
     * as the subject.
     *
     * @param hitX NaN when the source has no strike point
     * @return whether it was taken
     */
    public boolean offer(@Nullable Ref<EntityStore> entity, double hitX, double hitY, double hitZ)
    {
        if (entity == null || !entity.isValid()) return false;

        QueryCollect rules = this.collect[QueryKind.ENTITY.ordinal()];
        if (rules == null) return false;
        if (full(QueryKind.ENTITY))
        {
            this.capped++;
            return false;
        }

        this.offered++;

        // Dropped items are not bodies unless asked for (Drops).
        if (!rules.items() && Drops.isItem(this.ctx.getStore(), entity))
        {
            this.filtered++;
            return false;
        }

        if (!rules.test(this.ctx, entity))
        {
            this.filtered++;
            return false;
        }

        // What the world allows, independent of the file (Reach).
        if (!Reach.Policies.allowed(this.ctx, entity))
        {
            this.filtered++;
            return false;
        }

        // Bounds resolved once for sight and ordering, only for candidates that passed the filter.
        boolean needsBox = (rules.lineOfSight() && !this.sourceOccludes && this.hasOrigin)
            || ordering(QueryKind.ENTITY);
        if (needsBox && !this.bounds.of(this.ctx.getStore(), entity)) return false;

        if (rules.lineOfSight() && !this.sourceOccludes && this.hasOrigin
            && !Sight.clear(terrain(), this.originX, this.originY, this.originZ, this.bounds))
        {
            this.blind++;
            return false;
        }

        if (ordering(QueryKind.ENTITY))
        {
            if (this.ordered == null)
                this.ordered = new Ranked(this.caps[QueryKind.ENTITY.ordinal()], rules.order() == QueryOrder.FARTHEST);

            return this.ordered.offer(entity,
                this.bounds.distanceSquaredTo(this.originX, this.originY, this.originZ), hitX, hitY, hitZ);
        }

        rules.take(this.ctx, entity);
        this.out.add(entity, hitX, hitY, hitZ);
        this.taken[QueryKind.ENTITY.ordinal()]++;
        // After the take: whatever stopped the sweep was still reached by it.
        if (rules.stops(this.ctx, entity)) this.stopped[QueryKind.ENTITY.ordinal()] = true;
        return true;
    }

    /** Offers a position, bound as the context's block while the filter runs. */
    public boolean offer(int x, int y, int z)
    {
        QueryCollect rules = this.collect[QueryKind.BLOCK.ordinal()];
        if (rules == null || full(QueryKind.BLOCK)) return false;
        if (!atBlock(rules, x, y, z, false)) return false;

        this.out.add(x, y, z);
        this.taken[QueryKind.BLOCK.ordinal()]++;
        if (rules.hasUntil() && atBlock(rules, x, y, z, true)) this.stopped[QueryKind.BLOCK.ordinal()] = true;
        return true;
    }

    /** Runs the filter (or with {@code stops}, the {@code Until}) with the position bound as the block. */
    private boolean atBlock(QueryCollect rules, int x, int y, int z, boolean stops)
    {
        // Locals, not an allocated binding record: this runs per position.
        int outerX = this.ctx.blockX();
        int outerY = this.ctx.blockY();
        int outerZ = this.ctx.blockZ();
        boolean outerHad = this.ctx.hasBlock();

        this.ctx.setBlock(x, y, z, true);
        try
        {
            return stops ? rules.stops(this.ctx, null) : rules.test(this.ctx, null);
        }
        finally
        {
            this.ctx.setBlock(outerX, outerY, outerZ, outerHad);
        }
    }

    /** Offers a member by interned id, bound as {@code $Each} during the test. */
    public boolean offerMember(int id)
    {
        QueryCollect rules = this.collect[QueryKind.MEMBER.ordinal()];
        if (rules == null || full(QueryKind.MEMBER)) return false;

        int outer = this.ctx.beginElement(id);
        try
        {
            if (!rules.test(this.ctx, null)) return false;
        }
        finally
        {
            this.ctx.endElement(outer);
        }

        this.out.addMember(id);
        this.taken[QueryKind.MEMBER.ordinal()]++;
        return true;
    }

    // ======================== REPORTING ========================
    /** One debug line: what was offered and where it went. Read after {@link #finish}. */
    public String tally()
    {
        StringBuilder line = new StringBuilder();
        line.append("offered ").append(this.offered)
            .append(" -> took ").append(this.taken[QueryKind.ENTITY.ordinal()]);

        if (this.filtered > 0) line.append(", filtered ").append(this.filtered);
        if (this.blind > 0) line.append(", blind ").append(this.blind);
        if (this.capped > 0) line.append(", past cap ").append(this.capped);

        int blocks = this.taken[QueryKind.BLOCK.ordinal()];
        if (blocks > 0) line.append("; blocks ").append(blocks);

        int members = this.taken[QueryKind.MEMBER.ordinal()];
        if (members > 0) line.append("; members ").append(members);

        return line.toString();
    }

    /** Drains an ordered buffer into the result. Call once after every sweep (no-op when unordered). */
    public void finish()
    {
        if (this.ordered == null) return;

        // Once is recorded only for what survived the ranking.
        QueryCollect rules = this.collect[QueryKind.ENTITY.ordinal()];
        if (rules != null && rules.hasOnce())
        {
            for (int i = 0; i < this.ordered.size(); i++) rules.take(this.ctx, this.ordered.entity(i));
        }

        this.taken[QueryKind.ENTITY.ordinal()] += this.ordered.size();
        this.ordered.drain(this.out);
        this.ordered = null;
    }
}
