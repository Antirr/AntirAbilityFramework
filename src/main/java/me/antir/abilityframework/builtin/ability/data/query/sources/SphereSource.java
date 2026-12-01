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
 * Everything within a radius: the plain area sweep.
 *
 * <pre>
 * { "Query": { "Sphere": { "Radius": 6 } } }
 * { "Query": { "Sphere": { "Radius": "4 + Level", "IncludeCaster": true } } }
 * </pre>
 *
 * <ul>
 * <li>Entities only; block volumes belong to {@code Volume}.</li>
 * <li>The caster is excluded unless {@code IncludeCaster}, also when {@code At} ({@link SweepOrigin})
 *     moves the centre.</li>
 * <li>Range is measured to the nearest part of the candidate's box, not its origin.</li>
 * <li>Terrain is left to the collector's sight test.</li>
 * </ul>
 */
public final class SphereSource implements IQuerySource
{
    /** Broad-phase slack so a body whose origin is outside but box is inside is gathered (as the engine does). */
    private static final double BOUNDS_SLACK = 3.0;

    private final Value radius;
    private final boolean includeCaster;

    /** A {@link SweepOrigin} code. */
    private final int at;

    public SphereSource(Value radius, boolean includeCaster, int at)
    {
        this.radius = radius;
        this.includeCaster = includeCaster;
        this.at = at;
    }

    @Nullable
    public static IQuerySource compile(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (!Bson.has(config, "Radius"))
        {
            out.error("Radius", "a sphere needs a radius to sweep");
            return null;
        }
        return new SphereSource(
            out.value(Bson.get(config, "Radius"), "Sphere.Radius", 0.0f),
            Bson.bool(config, "IncludeCaster", false),
            SweepOrigin.compile(config, out));
    }

    @Override
    public int kinds() {
        return QueryKind.ENTITY.bit();
    }

    @Override
    public void outline(AbilityContext ctx, QueryDebug draw)
    {
        double range = this.radius.get(ctx);
        if (range <= 0.0) return;

        Vector3d centre = SweepOrigin.of(ctx, this.at);
        // Broad-phase slack is not drawn; nothing is taken on it.
        if (centre != null) draw.sphere(centre, range, range, range);
    }

    @Override
    public void collect(QueryCollector out)
    {
        if (!out.wants(QueryKind.ENTITY)) return;

        AbilityContext ctx = out.context();
        double range = this.radius.get(ctx);
        if (range <= 0.0) return;

        Vector3d centre = SweepOrigin.of(ctx, this.at);
        if (centre == null) return;

        out.origin(centre.x, centre.y, centre.z);

        List<Ref<EntityStore>> found = ctx.cast().candidates();
        Aim.nearby(ctx, centre, range + BOUNDS_SLACK, found);

        Ref<EntityStore> caster = ctx.getCasterRef();
        Bounds bounds = new Bounds();
        double reachSq = range * range;

        for (int i = 0; i < found.size(); i++)
        {
            Ref<EntityStore> candidate = found.get(i);
            if (!this.includeCaster && candidate.getIndex() == caster.getIndex()) continue;
            if (out.full(QueryKind.ENTITY)) return;

            // The real range test, against the box.
            if (!bounds.of(ctx.getStore(), candidate)) continue;
            if (bounds.distanceSquaredTo(centre.x, centre.y, centre.z) > reachSq) continue;

            out.offer(candidate);
        }
    }
}
