package me.antir.abilityframework.builtin.ability.data.actions.selection;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.IQuerySource;
import me.antir.abilityframework.builtin.ability.data.query.QueryCollect;
import me.antir.abilityframework.builtin.ability.data.query.QueryCollector;
import me.antir.abilityframework.builtin.ability.data.query.QueryDebug;
import me.antir.abilityframework.builtin.ability.data.query.QueryKind;
import me.antir.abilityframework.builtin.ability.data.query.QueryResult;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

/**
 * Sweeps once and keeps what it found, for loops to consume.
 *
 * <pre>
 * { "Query": { "Frustum": { "Range": "@Reach", "Angle": "@Arc" },
 *              "Collect": { "Entities": "!Marker.Ally", "Blocks": {} } } }
 * { "Query": { "Key": "Hurt", "Limbs": "Severed" } }
 * </pre>
 *
 * Separate from {@code ForEach} so one sweep feeds several bodies and can happen at a different time
 * (query in a wind-up, act on release). Never stops the cast; an empty result is an answer.
 *
 * <ul>
 * <li>The body key naming a registered source is the sweep; exactly one is allowed.</li>
 * <li>{@code Key}: store under a name; unkeyed loops read the last query.</li>
 * <li>{@code Collect}: kinds to gather (list), or per-kind rules (object) with {@code Where},
 *     {@code Limit}, {@code Order} and {@code LineOfSight} (on by default for entities). See
 *     {@code QueryCollect}. Absent collects everything the source yields.</li>
 * </ul>
 */
public final class Query implements IAction
{
    /** Unkeyed loops read {@code lastQuery}, not this. */
    private static final String DEFAULT_KEY = "";

    private final String key;
    private final IQuerySource source;

    /** The authored source name, for the debug tally (several names can share one class). */
    private final String sourceName;

    /** By {@link QueryKind#ordinal}, null where a kind is not collected. */
    private final QueryCollect[] collect;

    public Query(String key, IQuerySource source, String sourceName, QueryCollect[] collect)
    {
        this.key = key;
        this.source = source;
        this.sourceName = sourceName;
        this.collect = collect;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Query", "expects an object naming what to sweep");
            return;
        }

        String key = Bson.str(config, "Key", DEFAULT_KEY);
        String named = sourceName(config, out);
        if (named == null) return;

        IQuerySource source = readSource(named, config, out);
        if (source == null) return;

        QueryCollect[] collect = readCollect(config, source, out);
        if (collect == null) return;

        out.emit(new Query(key == null ? DEFAULT_KEY : key, source, named, collect));
    }

    /** The one registered source key in the body; zero or two is a load error. */
    @Nullable
    private static String sourceName(BsonDocument config, AbilityCompile out)
    {
        String name = null;
        for (Map.Entry<String, BsonValue> field : config.entrySet())
        {
            String candidate = field.getKey();
            if (Bson.isComment(candidate) || !AbilityVocabulary.hasQuerySource(candidate)) continue;
            if (name != null)
            {
                out.error(candidate, "a query sweeps one thing; '" + name + "' is already its source."
                    + " Two shapes is two queries");
                return null;
            }
            name = candidate;
        }

        if (name == null)
        {
            out.error("Query", "names no registered source — write the thing to sweep as the key,"
                + " like { \"Frustum\": { \"Range\": 4 } }");
        }
        return name;
    }

    @Nullable
    private static IQuerySource readSource(String name, BsonDocument config, AbilityCompile out)
    {
        AbilityVocabulary.QuerySourceBuilder builder = AbilityVocabulary.querySource(name);
        out.push(name);
        try
        {
            IQuerySource source = builder.build(Bson.get(config, name), out);
            if (source == null) return null;
            if (source.kinds() == 0)
            {
                out.error("produces nothing at all");
                return null;
            }
            return source;
        }
        catch (RuntimeException e)
        {
            out.error("failed to compile: " + e);
            return null;
        }
        finally
        {
            out.pop();
        }
    }

    /**
     * Reads {@code Collect}, defaulting to everything the source can produce. A kind the source cannot
     * produce is a load error.
     */
    @Nullable
    private static QueryCollect[] readCollect(BsonDocument config, IQuerySource source, AbilityCompile out)
    {
        QueryCollect[] collect = new QueryCollect[QueryKind.VALUES.length];
        BsonValue authored = Bson.get(config, "Collect");

        if (authored == null || authored.isNull())
        {
            for (QueryKind kind : QueryKind.VALUES)
            {
                if ((source.kinds() & kind.bit()) != 0) collect[kind.ordinal()] = QueryCollect.everything();
            }
            return collect;
        }

        out.push("Collect");
        try
        {
            if (authored.isArray())
            {
                for (BsonValue named : Bson.asList(authored))
                {
                    QueryKind kind = kindOf(Bson.asString(named), source, out);
                    if (kind == null) return null;
                    collect[kind.ordinal()] = QueryCollect.everything();
                }
                return collect;
            }

            BsonDocument rules = Bson.asDoc(authored);
            if (rules == null)
            {
                out.error("Collect", "is a list of kinds, or an object of kind to filter");
                return null;
            }
            for (Map.Entry<String, BsonValue> field : rules.entrySet())
            {
                if (Bson.isComment(field.getKey())) continue;
                QueryKind kind = kindOf(field.getKey(), source, out);
                if (kind == null) return null;

                out.push(field.getKey());
                try
                {
                    collect[kind.ordinal()] = QueryCollect.compile(field.getValue(), kind, out);
                }
                finally
                {
                    out.pop();
                }
            }
            return collect;
        }
        finally
        {
            out.pop();
        }
    }

    @Nullable
    private static QueryKind kindOf(@Nullable String authored, IQuerySource source, AbilityCompile out)
    {
        QueryKind kind = QueryKind.of(authored);
        if (kind == null)
        {
            out.error(String.valueOf(authored), "is not a kind of thing; write one of " + QueryKind.spellings());
            return null;
        }
        if ((source.kinds() & kind.bit()) == 0)
        {
            out.error(String.valueOf(authored), "cannot come out of this source");
            return null;
        }
        return kind;
    }

    // ======================== EXECUTION ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        // The source decides whether a probe may run it (cheap ones must, expensive ones must not).
        // A skipped sweep still empties the result so loops never see a stale one.
        if (ctx.probing && !this.source.probeable())
        {
            ctx.cast().queryFor(this.key);
            return;
        }

        QueryResult out = ctx.cast().queryFor(this.key);
        QueryCollector collector = new QueryCollector(ctx, out, this.collect, this.source.resolvesOcclusion());

        // Drawn before the sweep: a carve changes the terrain the outline would measure.
        QueryDebug draw = QueryDebug.open(ctx, this.source);
        if (draw != null) this.source.outline(ctx, draw);

        this.source.collect(collector);
        // Flushes an ordered sweep's buffer; unconditional so an early return in collect() loses nothing.
        collector.finish();

        // After finish(). Without a draw this reports to the log only (it may run every pulse).
        QueryDebug.report(ctx, this.sourceName, this.key, collector, draw != null);
    }
}
