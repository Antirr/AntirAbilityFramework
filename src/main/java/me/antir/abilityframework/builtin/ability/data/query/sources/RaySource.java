package me.antir.abilityframework.builtin.ability.data.query.sources;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.raycast.RaycastAABB;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.query.IQuerySource;
import me.antir.abilityframework.builtin.ability.data.query.QueryCollector;
import me.antir.abilityframework.builtin.ability.data.query.Drops;
import me.antir.abilityframework.builtin.ability.data.query.QueryDebug;
import me.antir.abilityframework.builtin.ability.data.query.QueryKind;
import me.antir.abilityframework.builtin.ability.data.query.Ranked;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import me.antir.abilityframework.builtin.ability.data.values.terms.ConstructTerm;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nullable;
import java.util.List;

/**
 * What the caster is looking at: a line from the eye, entities ordered nearest first (with
 * {@code Limit: 1}, how an ability picks a single target). Each entity carries its hit point.
 *
 * <pre>
 * { "Query": { "Ray": { "Range": 20, "Radius": 0.5, "ThroughBlocks": true } } }
 * { "Ray": { "Range": 12, "Radius": 0.6, "BlockRadius": 1.25, "Blocks": "AllScatter" } }
 * { "Ray": { "Range": 22, "BlockDepth": 3 }, "Collect": { "Blocks": { "Limit": 6 } } }
 * { "Ray": { "Range": 3.4, "ThroughEntities": "@damage &gt;= 4" } }
 * </pre>
 *
 * <ul>
 * <li>{@code Radius}: inflates the line into a cylinder for entities (aim assist). Never used for
 *     occlusion or the block half.</li>
 * <li>Blocks stop the ray (by block hitbox, {@link Blocks#raycast}, not cell) unless
 *     {@code ThroughBlocks}; the stopping block is collected, entities behind it are not.
 *     {@link #resolvesOcclusion} is true.</li>
 * <li>{@code BlockRadius}: terrain aim assist, only as a fallback when the line produced no acceptable
 *     block (applied over a usable answer it would pick the floor at the caster's feet). Never moves
 *     where the ray stops; off under {@code ThroughBlocks}; blocks whose inflated box contains the eye
 *     are rejected.</li>
 * <li>{@code Blocks}: a {@code BlockTypeList} asset ({@code AllScatter}, {@code Soils}, {@code Ores},
 *     ...) the block half is restricted to. With a list, the search anchors on where the crosshair
 *     landed (walking the line would pick the tuft at the caster's feet); into open sky there is no
 *     answer.</li>
 * <li>{@code BlockDepth}: bore; take this many blocks along the line, stopping one included. Only the
 *     block half changes (entities behind stay sheltered). Dropped if {@code BlockRadius} answered.</li>
 * <li>A body between the eye and the block takes the blow: no block (or bore) is collected, unless
 *     {@code ThroughEntities} (bool or per-cast condition). The caster's own constructs, drops and the
 *     caster never shield.</li>
 * </ul>
 */
public final class RaySource implements IQuerySource
{
    /** Near-line search sample step; the scanned neighbourhood is sized from it so no cell is skipped. */
    private static final double NEAR_STEP = 0.5;

    private final Value range;
    @Nullable
    private final Value radius;

    @Nullable
    private final Value blockRadius;

    @Nullable
    private final String blockList;

    @Nullable
    private final Value blockDepth;

    private final boolean throughBlocks;
    private final boolean throughEntities;
    @Nullable
    private final Predicate throughEntitiesWhen;

    public RaySource(Value range, @Nullable Value radius, @Nullable Value blockRadius,
                     @Nullable String blockList, @Nullable Value blockDepth, boolean throughBlocks,
                     boolean throughEntities, @Nullable Predicate throughEntitiesWhen)
    {
        this.range = range;
        this.radius = radius;
        this.blockRadius = blockRadius;
        this.blockList = blockList;
        this.blockDepth = blockDepth;
        this.throughBlocks = throughBlocks;
        this.throughEntities = throughEntities;
        this.throughEntitiesWhen = throughEntitiesWhen;
    }

    @Nullable
    public static IQuerySource compile(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (!Bson.has(config, "Range"))
        {
            out.error("Range", "a ray needs a range to travel");
            return null;
        }

        // A boolean literal or a per-cast condition.
        BsonValue pierce = Bson.get(config, "ThroughEntities");
        boolean literal = pierce != null && pierce.isBoolean();

        // Not validated here: block lists may load after abilities. Blocks.inList warns once at use.
        String blockList = Bson.str(config, "Blocks", null);

        return new RaySource(
            out.value(Bson.get(config, "Range"), "Ray.Range", 0.0f),
            Bson.has(config, "Radius") ? out.value(Bson.get(config, "Radius"), "Ray.Radius", 0.0f) : null,
            Bson.has(config, "BlockRadius")
                ? out.value(Bson.get(config, "BlockRadius"), "Ray.BlockRadius", 0.0f) : null,
            blockList,
            Bson.has(config, "BlockDepth")
                ? out.value(Bson.get(config, "BlockDepth"), "Ray.BlockDepth", 1.0f) : null,
            Bson.bool(config, "ThroughBlocks", false),
            literal && pierce.asBoolean().getValue(),
            pierce != null && !pierce.isNull() && !literal
                ? out.predicate(pierce, "Ray.ThroughEntities") : null);
    }

    @Override
    public int kinds() {
        return QueryKind.ENTITY.bit() | QueryKind.BLOCK.bit();
    }

    @Override
    public boolean resolvesOcclusion() {
        return true;
    }

    @Override
    public void outline(AbilityContext ctx, QueryDebug draw)
    {
        double reach = this.range.get(ctx);
        if (reach <= 0.0) return;

        Vector3d origin = Aim.origin(ctx);
        Vector3d dir = Aim.direction(ctx);
        if (origin == null || dir == null) return;

        double thick = this.radius == null ? 0.0 : this.radius.get(ctx) * 2.0;

        // Draw to where it stops, with the stopping block marked. The extra raycast only runs while
        // debugging, which keeps debug plumbing out of collect().
        if (this.throughBlocks)
        {
            draw.ray(origin, dir, reach, thick);
            return;
        }

        Vector3i found = new Vector3i();
        int depth = this.blockDepth != null ? (int) this.blockDepth.get(ctx) : 1;
        IntArrayList behind = depth > 1 ? new IntArrayList((depth - 1) * 3) : null;
        double t = Blocks.raycast(ctx.world(), origin.x, origin.y, origin.z,
            dir.x, dir.y, dir.z, reach, found, depth, behind);

        if (Double.isNaN(t))
        {
            draw.ray(origin, dir, reach, thick);
            return;
        }

        draw.ray(origin, dir, t, thick);
        draw.block(found.x, found.y, found.z);
        if (behind == null) return;

        for (int i = 0; i + 2 < behind.size(); i += 3)
        {
            draw.block(behind.getInt(i), behind.getInt(i + 1), behind.getInt(i + 2));
        }
    }

    @Override
    public void collect(QueryCollector out)
    {
        AbilityContext ctx = out.context();
        double reach = this.range.get(ctx);
        if (reach <= 0.0) return;

        Vector3d origin = Aim.origin(ctx);
        Vector3d dir = Aim.direction(ctx);
        if (origin == null || dir == null) return;

        out.origin(origin.x, origin.y, origin.z);

        // Block half first even for entity-only sweeps: where the ray stops decides cover.
        double maxT = reach;
        Vector3i hit = null;
        // Bored blocks past the stopping one (x,y,z triples); null unless boring.
        IntArrayList behind = null;
        if (!this.throughBlocks)
        {
            Vector3i found = new Vector3i();
            int depth = this.blockDepth != null && out.wants(QueryKind.BLOCK)
                ? (int) this.blockDepth.get(ctx) : 1;
            if (depth > 1) behind = new IntArrayList((depth - 1) * 3);

            double t = Blocks.raycast(ctx.world(), origin.x, origin.y, origin.z,
                dir.x, dir.y, dir.z, reach, found, depth, behind);
            if (!Double.isNaN(t))
            {
                maxT = Math.min(maxT, t);
                hit = found;
            }
        }

        // Distance to the block that will be collected (differs from maxT when aim assist chose it):
        // maxT decides cover for entities, blockT decides whether a body stands in front of the block.
        double blockT = maxT;

        // Whether the crosshair landed on terrain at all, as distinct from finding a wanted block.
        boolean landed = hit != null;

        // A block not in the list is only the aim point, not a candidate.
        if (hit != null && this.blockList != null
            && !Blocks.inList(this.blockList, Blocks.idAt(ctx.world(), hit.x, hit.y, hit.z))) hit = null;

        // Terrain aim assist, only when the line produced no wanted block; maxT is already fixed.
        if (hit == null && this.blockRadius != null && !this.throughBlocks && out.wants(QueryKind.BLOCK))
        {
            double tolerance = this.blockRadius.get(ctx);
            // A listed search into open sky has no answer.
            if (tolerance > 0.0 && (landed || this.blockList == null))
            {
                Vector3i near = new Vector3i();
                // Anchor on the landing point if there is one, else on the line.
                double t = landed
                    ? nearPoint(ctx, origin, dir, maxT, tolerance, near)
                    : nearLine(ctx, origin, dir, maxT, tolerance, near);
                if (!Double.isNaN(t))
                {
                    hit = near;
                    blockT = t;
                    // The bore belongs to the line, which no longer answered.
                    behind = null;
                }
            }
        }

        boolean wantsBlocks = out.wants(QueryKind.BLOCK);
        boolean takeBlock = hit != null && wantsBlocks;
        boolean takeEntities = out.wants(QueryKind.ENTITY);
        boolean bodiesStopIt = wantsBlocks && (takeBlock || behind != null) && !pierces(ctx);
        if (!takeEntities && !bodiesStopIt)
        {
            offerBlocks(out, ctx, takeBlock ? hit : null, behind);
            return;
        }

        double hitRadius = this.radius == null ? 0.0 : Math.max(0.0, this.radius.get(ctx));
        List<Ref<EntityStore>> candidates = ctx.cast().candidates();
        // Gathered once around the segment's middle, shared by occlusion and the entity sweep.
        Aim.nearby(ctx, new Vector3d(origin).fma(maxT * 0.5, dir), maxT * 0.5 + hitRadius + 3.0, candidates);

        // Measured on the true line, not the Radius-fattened one.
        if (bodiesStopIt && shielded(ctx, candidates, origin, dir, blockT))
        {
            takeBlock = false;
            behind = null;
        }
        offerBlocks(out, ctx, takeBlock ? hit : null, behind);

        if (takeEntities) collectEntities(out, ctx, candidates, origin, dir, maxT, hitRadius);
    }

    /**
     * The stopping block, then the bored ones, nearest first. A {@code hit} refused by the list still
     * lets listed bored blocks through (an unlisted wall is not cover).
     */
    private void offerBlocks(QueryCollector out, AbilityContext ctx, @Nullable Vector3i hit,
                             @Nullable IntArrayList behind)
    {
        if (hit != null) out.offer(hit.x, hit.y, hit.z);
        if (behind == null) return;

        for (int i = 0; i + 2 < behind.size(); i += 3)
        {
            if (out.full(QueryKind.BLOCK)) return;

            int x = behind.getInt(i);
            int y = behind.getInt(i + 1);
            int z = behind.getInt(i + 2);
            if (this.blockList != null
                && !Blocks.inList(this.blockList, Blocks.idAt(ctx.world(), x, y, z))) continue;

            out.offer(x, y, z);
        }
    }

    /**
     * The listed block nearest the landing point (one neighbourhood scan), or {@link Blocks#NO_HIT}.
     *
     * @param landing how far along the line the crosshair landed
     * @return {@code landing} (a distance along the line, for the caller's occlusion test), not the
     *         distance from the anchor
     */
    private double nearPoint(AbilityContext ctx, Vector3d origin, Vector3d dir, double landing,
                             double tolerance, Vector3i found)
    {
        World world = ctx.world();
        if (world == null) return Blocks.NO_HIT;

        double anchorX = origin.x + dir.x * landing;
        double anchorY = origin.y + dir.y * landing;
        double anchorZ = origin.z + dir.z * landing;

        int centreX = (int) Math.floor(anchorX);
        int centreY = (int) Math.floor(anchorY);
        int centreZ = (int) Math.floor(anchorZ);

        // +1: the anchor can sit anywhere inside its cell.
        int span = (int) Math.ceil(tolerance) + 1;
        int air = Blocks.air();

        int bestX = 0;
        int bestY = 0;
        int bestZ = 0;
        double bestDistance = Double.MAX_VALUE;

        int fromY = centreY - span;
        int toY = centreY + span;

        for (int x = centreX - span; x <= centreX + span; x++)
        {
            for (int z = centreZ - span; z <= centreZ + span; z++)
            {
                for (int y = fromY; y <= toY; y++)
                {
                    int id = Blocks.idAt(world, x, y, z);
                    if (id == Integer.MIN_VALUE || id == air) continue;
                    if (!Blocks.inList(this.blockList, id)) continue;

                    // Distance to the cell's box, so the anchor's own cell measures zero.
                    double dx = anchorX < x ? x - anchorX : Math.max(0.0, anchorX - (x + 1));
                    double dy = anchorY < y ? y - anchorY : Math.max(0.0, anchorY - (y + 1));
                    double dz = anchorZ < z ? z - anchorZ : Math.max(0.0, anchorZ - (z + 1));
                    double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (distance > tolerance || distance >= bestDistance) continue;

                    bestDistance = distance;
                    bestX = x;
                    bestY = y;
                    bestZ = z;
                }
            }
        }

        if (bestDistance == Double.MAX_VALUE) return Blocks.NO_HIT;

        found.set(bestX, bestY, bestZ);
        return landing;
    }

    /**
     * The first non-clutter block the tolerance-inflated line enters, as a distance along the line, or
     * {@link Blocks#NO_HIT}. Same rule as entity {@code Radius} (inflate the box, earliest entry); a
     * negative entry from {@code RaycastAABB} rejects boxes containing the eye.
     *
     * <p>Only for a listless ray into open sky. Costs up to a few thousand palette reads, so keypress
     * use only, never a pulse.
     *
     * @param found written with the winning cell; untouched when nothing is found
     */
    private double nearLine(AbilityContext ctx, Vector3d origin, Vector3d dir, double reach,
                            double tolerance, Vector3i found)
    {
        World world = ctx.world();
        if (world == null || reach <= 0.0) return Blocks.NO_HIT;

        // Smallest neighbourhood per sample that cannot skip a cell within tolerance of the line.
        int span = (int) Math.ceil(tolerance + NEAR_STEP * 0.5 + 0.5);
        int air = Blocks.air();
        double bestT = Blocks.NO_HIT;

        for (double along = 0.0; along <= reach; along += NEAR_STEP)
        {
            // Later samples cannot reach back before the best hit.
            if (!Double.isNaN(bestT) && along - span - tolerance > bestT) break;

            int cx = (int) Math.floor(origin.x + dir.x * along);
            int cy = (int) Math.floor(origin.y + dir.y * along);
            int cz = (int) Math.floor(origin.z + dir.z * along);

            int fromY = cy - span;
            int toY = cy + span;

            for (int x = cx - span; x <= cx + span; x++)
            {
                for (int z = cz - span; z <= cz + span; z++)
                {
                    for (int y = fromY; y <= toY; y++)
                    {
                        // Skip air, unloaded and clutter (grass must not beat the wall behind it).
                        int id = Blocks.idAt(world, x, y, z);
                        if (id == Integer.MIN_VALUE || id == air || Blocks.clutter(id)) continue;

                        double t = RaycastAABB.intersect(
                            x - tolerance, y - tolerance, z - tolerance,
                            x + 1 + tolerance, y + 1 + tolerance, z + 1 + tolerance,
                            origin.x, origin.y, origin.z, dir.x, dir.y, dir.z);
                        if (!Double.isFinite(t) || t < 0.0 || t > reach) continue;
                        if (!Double.isNaN(bestT) && t >= bestT) continue;

                        bestT = t;
                        found.set(x, y, z);
                    }
                }
            }
        }
        return bestT;
    }

    private boolean pierces(AbilityContext ctx)
    {
        if (this.throughEntities) return true;
        return this.throughEntitiesWhen != null && this.throughEntitiesWhen.test(ctx);
    }

    /**
     * Whether a body stands between the eye and the block. The caster's own constructs never shield
     * (an orb kept on the crosshair would block its own terrain damage; {@code Where} cannot reach
     * this test); other people's constructs do.
     */
    private static boolean shielded(AbilityContext ctx, List<Ref<EntityStore>> candidates,
                                    Vector3d origin, Vector3d dir, double blockT)
    {
        Ref<EntityStore> caster = ctx.getCasterRef();
        Bounds bounds = new Bounds();

        for (int i = 0; i < candidates.size(); i++)
        {
            Ref<EntityStore> candidate = candidates.get(i);
            if (candidate.getIndex() == caster.getIndex()) continue;
            if (ConstructTerm.isOwnConstruct(ctx, candidate)) continue;
            if (Drops.isItem(ctx.getStore(), candidate)) continue;
            if (!bounds.of(ctx.getStore(), candidate)) continue;

            double t = hitDistance(bounds, origin, dir, blockT, 0.0);
            if (Double.isFinite(t) && t < blockT) return true;
        }
        return false;
    }

    /**
     * Entities the ray passes through, nearest first: all hits are gathered and insertion-sorted (on
     * primitives) before any is offered, so the cap keeps the ones aimed at.
     */
    private void collectEntities(QueryCollector out, AbilityContext ctx, List<Ref<EntityStore>> candidates,
                                 Vector3d origin, Vector3d dir, double maxT, double hitRadius)
    {
        Ref<EntityStore> caster = ctx.getCasterRef();
        Bounds bounds = new Bounds();
        // Nearest along the ray first; uncapped, so every hit is kept.
        Ranked hits = new Ranked(0, false);

        for (int i = 0; i < candidates.size(); i++)
        {
            Ref<EntityStore> candidate = candidates.get(i);
            if (candidate.getIndex() == caster.getIndex()) continue;
            if (!bounds.of(ctx.getStore(), candidate)) continue;

            double t = hitDistance(bounds, origin, dir, maxT, hitRadius);
            if (!Double.isFinite(t)) continue;

            hits.offer(candidate, t, origin.x + dir.x * t, origin.y + dir.y * t, origin.z + dir.z * t);
        }

        for (int i = 0; i < hits.size(); i++)
        {
            if (out.full(QueryKind.ENTITY)) return;

            out.offer(hits.entity(i), hits.hitX(i), hits.hitY(i), hits.hitZ(i));
        }
    }

    /** Distance along the ray, or {@code NaN} for a miss. */
    private static double hitDistance(Bounds bounds, Vector3d origin, Vector3d dir, double maxT, double radius)
    {
        double t = RaycastAABB.intersect(
            bounds.minX - radius, bounds.minY - radius, bounds.minZ - radius,
            bounds.maxX + radius, bounds.maxY + radius, bounds.maxZ + radius,
            origin.x, origin.y, origin.z, dir.x, dir.y, dir.z);
        return Double.isFinite(t) && t >= 0.0 && t <= maxT ? t : Double.NaN;
    }
}
