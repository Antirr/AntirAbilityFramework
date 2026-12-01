package me.antir.abilityframework.builtin.ability.data.query.sources;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Area;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.query.IQuerySource;
import me.antir.abilityframework.builtin.ability.data.query.QueryCollector;
import me.antir.abilityframework.builtin.ability.data.query.QueryKind;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Whoever is standing in an area: the occupant set an {@link Area} already keeps.
 *
 * <pre>
 * { "Query": { "Inside": {} } }   // whoever is in the area THIS entity carries
 * </pre>
 *
 * <ul>
 * <li>Only the carrier's own area. To read another entity's, {@code Tell} it and query there (nothing
 *     indexes definitions back to live entities).</li>
 * <li>A read, not a sweep: costs a map iteration, and yields exactly the set the area decided
 *     (including {@code Require} and hysteresis).</li>
 * <li>Order is the occupant map's (arbitrary). No origin is reported, so a sorting {@code Order} has
 *     no effect.</li>
 * </ul>
 */
public final class InsideSource implements IQuerySource
{
    private static final InsideSource INSTANCE = new InsideSource();

    private InsideSource() {}

    @Nullable
    public static IQuerySource compile(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (config != null)
        {
            for (String key : config.keySet())
            {
                if (Bson.isComment(key)) continue;
                out.error(key, "is not something Inside takes — it reads the area this entity carries."
                    + " To read another's, Tell it and query there");
            }
        }
        return INSTANCE;
    }

    @Override
    public int kinds() {
        return QueryKind.ENTITY.bit();
    }

    @Override
    public void collect(QueryCollector out)
    {
        if (!out.wants(QueryKind.ENTITY)) return;

        AbilityContext ctx = out.context();
        Ref<EntityStore> carrier = ctx.getCasterRef();
        if (carrier == null || !carrier.isValid()) return;

        Area area = ctx.getComponent(carrier, Area.getComponentType());
        if (area == null || area.isEmpty()) return;

        for (Ref<EntityStore> occupant : area.occupants.values())
        {
            if (occupant == null || !occupant.isValid()) continue;
            if (out.full(QueryKind.ENTITY)) return;
            out.offer(occupant);
        }
    }

}
