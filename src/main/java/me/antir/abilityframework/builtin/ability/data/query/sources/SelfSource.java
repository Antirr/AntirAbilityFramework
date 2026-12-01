package me.antir.abilityframework.builtin.ability.data.query.sources;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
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
 * The caster and/or the seeded subject, without touching the world.
 *
 * <pre>
 * { "Query": { "Self": {} } }
 * { "Query": { "Self": "Both" } }
 * { "Query": { "Self": { "Take": "Target" }, "Collect": { "Entities": "Stat.Target.Percent.Health &lt; 1" } } }
 * </pre>
 *
 * <ul>
 * <li>{@code Take}: {@code Caster} (default), {@code Target}, or {@code Both} (deduplicated).</li>
 * <li>The framework's only probeable source, so a gate built on a query (e.g. {@code StopWhenIdle}
 *     over the caster's own state) can answer.</li>
 * <li>Sets no origin, so no line of sight or ordering.</li>
 * </ul>
 */
public final class SelfSource implements IQuerySource
{
    private static final int CASTER = 0;
    private static final int TARGET = 1;
    private static final int BOTH = 2;

    private final int take;

    public SelfSource(int take) {
        this.take = take;
    }

    @Nullable
    public static IQuerySource compile(@Nullable BsonValue body, AbilityCompile out)
    {
        // A bare word, or {"Take": word}.
        String named = Bson.isScalar(body) ? Bson.asString(body) : null;
        if (named == null)
        {
            BsonDocument config = Bson.asDoc(body);
            named = Bson.str(config, "Take", "Caster");
        }

        int take = switch (named == null ? "Caster" : named)
        {
            case "Caster", "Self" -> CASTER;
            case "Target", "Subject" -> TARGET;
            case "Both" -> BOTH;
            default -> -1;
        };
        if (take < 0)
        {
            out.error("Take", "'" + named + "' is not one of Caster, Target or Both");
            return null;
        }
        return new SelfSource(take);
    }

    @Override
    public int kinds() {
        return QueryKind.ENTITY.bit();
    }

    @Override
    public boolean probeable() {
        return true;
    }

    @Override
    public void collect(QueryCollector out)
    {
        if (!out.wants(QueryKind.ENTITY)) return;

        AbilityContext ctx = out.context();
        if (this.take != TARGET) out.offer(ctx.getCasterRef());

        if (this.take == CASTER) return;

        Ref<EntityStore> target = ctx.getSeededTarget();
        if (target == null) return;
        // A caster who is their own subject is acted on once.
        if (this.take == BOTH && target.getIndex() == ctx.getCasterRef().getIndex()) return;

        out.offer(target);
    }
}
