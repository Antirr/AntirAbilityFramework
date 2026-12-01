package me.antir.abilityframework.builtin.ability.data.query.sources;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.query.IQuerySource;
import me.antir.abilityframework.builtin.ability.data.query.QueryCollector;
import me.antir.abilityframework.builtin.ability.data.query.QueryDebug;
import me.antir.abilityframework.builtin.ability.data.query.QueryKind;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.List;

/**
 * The arc in front of the caster that a swing covers.
 *
 * <pre>
 * { "Query": { "Frustum": { "Range": 3.5, "Angle": 70 } } }
 * </pre>
 *
 * <ul>
 * <li>{@code Angle}: full cone width in degrees (default 90); 360 is a sphere.</li>
 * <li>Yields entities and blocks from the same arc, so damage and breakage cannot drift apart.</li>
 * <li>Entities are tested by box ({@link Cone}), not origin. Terrain is left to the collector's sight
 *     test.</li>
 * <li>The block walk is capped at {@link #MAX_BLOCK_RANGE}; large block volumes belong to
 *     {@code Volume}.</li>
 * </ul>
 */
public final class FrustumSource implements IQuerySource
{
    private static final double MAX_BLOCK_RANGE = 8.0;

    /** Spatial query slack, so a body whose origin is out of range but whose box is not survives. */
    private static final double BOUNDS_SLACK = 3.0;

    private final Value range;
    private final Value angle;
    private final boolean includeCaster;

    public FrustumSource(Value range, Value angle, boolean includeCaster)
    {
        this.range = range;
        this.angle = angle;
        this.includeCaster = includeCaster;
    }

    @Nullable
    public static IQuerySource compile(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (!Bson.has(config, "Range"))
        {
            out.error("Range", "a frustum needs a range to reach");
            return null;
        }
        return new FrustumSource(
            out.value(Bson.get(config, "Range"), "Frustum.Range", 0.0f),
            Bson.has(config, "Angle") ? out.value(Bson.get(config, "Angle"), "Frustum.Angle", 90.0f) : null,
            Bson.bool(config, "IncludeCaster", false));
    }

    @Override
    public int kinds() {
        return QueryKind.ENTITY.bit() | QueryKind.BLOCK.bit();
    }

    @Override
    public void outline(AbilityContext ctx, QueryDebug draw)
    {
        double reach = this.range.get(ctx);
        if (reach <= 0.0) return;

        Vector3d origin = Aim.origin(ctx);
        Vector3d dir = Aim.direction(ctx);
        if (origin == null || dir == null) return;

        draw.sector(origin, dir, reach, this.angle == null ? 90.0 : this.angle.get(ctx));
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

        double minDot = Cone.minDot(this.angle == null ? 90.0 : this.angle.get(ctx));

        if (out.wants(QueryKind.ENTITY)) collectEntities(out, ctx, origin, dir, reach, minDot);
        if (out.wants(QueryKind.BLOCK)) collectBlocks(out, origin, dir, reach, minDot);
    }

    private void collectEntities(QueryCollector out, AbilityContext ctx, Vector3d origin, Vector3d dir,
                                 double reach, double minDot)
    {
        List<Ref<EntityStore>> found = ctx.cast().candidates();
        Aim.nearby(ctx, origin, reach + BOUNDS_SLACK, found);

        Ref<EntityStore> caster = ctx.getCasterRef();
        Bounds bounds = new Bounds();
        double reachSq = reach * reach;

        for (int i = 0; i < found.size(); i++)
        {
            if (out.full(QueryKind.ENTITY)) return;

            Ref<EntityStore> candidate = found.get(i);
            if (!this.includeCaster && candidate.getIndex() == caster.getIndex()) continue;
            if (!bounds.of(ctx.getStore(), candidate)) continue;

            if (bounds.distanceSquaredTo(origin.x, origin.y, origin.z) > reachSq) continue;
            if (!Cone.contains(bounds, origin.x, origin.y, origin.z, dir.x, dir.y, dir.z, reach, minDot)) continue;

            out.offer(candidate);
        }
    }

    /** Every block position in the cone, in no meaningful order (use {@code Ray} for "the one I look at"). */
    private void collectBlocks(QueryCollector out, Vector3d origin, Vector3d dir, double reach, double minDot)
    {
        double bounded = Math.min(reach, MAX_BLOCK_RANGE);
        int span = (int) Math.ceil(bounded);
        double reachSq = bounded * bounded;

        int baseX = (int) Math.floor(origin.x);
        int baseY = (int) Math.floor(origin.y);
        int baseZ = (int) Math.floor(origin.z);

        Vector3d toward = new Vector3d();
        for (int dx = -span; dx <= span; dx++)
        {
            for (int dy = -span; dy <= span; dy++)
            {
                for (int dz = -span; dz <= span; dz++)
                {
                    if (out.full(QueryKind.BLOCK)) return;

                    int x = baseX + dx;
                    int y = baseY + dy;
                    int z = baseZ + dz;

                    toward.set(x + 0.5 - origin.x, y + 0.5 - origin.y, z + 0.5 - origin.z);
                    double lengthSq = toward.lengthSquared();
                    if (lengthSq > reachSq) continue;

                    double length = Math.sqrt(lengthSq);
                    if (length > 1.0e-6 && toward.div(length).dot(dir) < minDot) continue;

                    out.offer(x, y, z);
                }
            }
        }
    }
}
