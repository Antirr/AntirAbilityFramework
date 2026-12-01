package me.antir.abilityframework.builtin.ability.data.query;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityRefs;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;

/**
 * The authored rules for taking one kind of thing out of a sweep.
 *
 * <pre>
 * "Collect": { "Entities": "!Marker.Ally" }
 * "Collect": { "Entities": { "Where": "Stat.Target.Percent.Health &lt; 1", "Limit": 8 },
 *              "Blocks":   {} }
 * "Collect": { "Entities": { "Limit": 3, "Order": "Nearest" } }
 * "Collect": { "Entities": { "Where":  [ "Construct.Owned.Blue_Orb", "Construct.Life &gt; 1" ],
 *                            "Unless": [ "Construct.IsOwner", "BlueAttuned" ] } }
 * "Collect": [ "Entities", "Blocks" ]
 * "Collect": { "Entities": { "Until": [ "Blocking", "Ward.Up" ], "Limit": 4 } }
 * "Collect": { "Entities": { "Once": { "For": 1.4, "Key": "Pull" } } }
 * </pre>
 *
 * <ul>
 * <li>{@code Where}: predicates that must all hold, with the candidate seeded as the subject (no filter
 *     language; hosts add terms). A bare string is {@code Where}.</li>
 * <li>{@code Unless}: predicates that together reject (the value layer has no {@code or}).</li>
 * <li>{@code Limit}: a value; zero or absent is uncapped. {@code Order} picks which ones a limit keeps
 *     ({@link QueryOrder}, entities only).</li>
 * <li>{@code Until}: any match ends the sweep, the matching candidate still taken. Meaningful only on
 *     sources that yield nearest-first (rays); combining with {@code Order} is a load error.</li>
 * <li>{@code Once}: take each entity at most once per N seconds, so a pulsing construct does not re-hit
 *     a body on consecutive beats. Memory lives on the sweeping construct (a player's sweep gets none);
 *     {@code Key} separates two sweeps' memories. Use a mark instead for state others must see.</li>
 * <li>{@code LineOfSight}: default true for entities; not offered for blocks (a raycast per block).</li>
 * <li>{@code Items}: include dropped items ({@link Drops}); entities only.</li>
 * </ul>
 */
public final class QueryCollect
{
    private static final Predicate[] NONE = new Predicate[0];

    private final Predicate[] where;

    private final Predicate[] until;

    private final Predicate[] unless;

    @Nullable
    private final Value limit;
    private final QueryOrder order;
    private final boolean lineOfSight;

    private final boolean items;

    /** Seconds a taken body stays untakeable; null when it may be retaken. */
    @Nullable
    private final Value once;

    /** Which of the construct's rings {@link #once} writes into. */
    private final int onceKey;

    public QueryCollect(@Nullable Predicate[] where, @Nullable Predicate[] unless, @Nullable Predicate[] until,
                        @Nullable Value limit, @Nullable QueryOrder order, boolean lineOfSight,
                        @Nullable Value once, int onceKey, boolean items)
    {
        this.where = where != null ? where : NONE;
        this.unless = unless != null ? unless : NONE;
        this.until = until != null ? until : NONE;
        this.limit = limit;
        this.order = order != null ? order : QueryOrder.SOURCE;
        this.lineOfSight = lineOfSight;
        this.once = once;
        this.onceKey = onceKey;
        this.items = items;
    }

    /** A kind with no authored body: take everything, line of sight on. */
    public static QueryCollect everything() {
        return new QueryCollect(NONE, NONE, NONE, null, QueryOrder.SOURCE, true, null, 0, false);
    }

    /**
     * Reads one entry of a {@code Collect} block.
     *
     * @param kind entity-only keys authored against blocks are load errors
     */
    public static QueryCollect compile(@Nullable BsonValue authored, QueryKind kind, AbilityCompile out)
    {
        if (authored == null || authored.isNull()) return everything();

        if (authored.isString())
            return new QueryCollect(new Predicate[] { out.predicate(authored, "Where") }, NONE, NONE,
                null, QueryOrder.SOURCE, true, null, 0, false);

        BsonDocument config = Bson.asDoc(authored);

        if (Bson.has(config, "Mask"))
            out.error("Mask", "is gone — it never reached any source. Filter with Where instead");

        return new QueryCollect(
            all(Bson.get(config, "Where"), "Where", out),
            all(Bson.get(config, "Unless"), "Unless", out),
            until(config, out),
            Bson.has(config, "Limit") ? out.value(Bson.get(config, "Limit"), "Collect.Limit", 0.0f) : null,
            order(config, kind, out),
            sight(config, kind, out),
            once(config, kind, out),
            onceKey(config),
            items(config, kind, out));
    }

    /** Error with an {@code Order}: an ordered cap has no "first reached" candidate to stop at. */
    private static Predicate[] until(@Nullable BsonDocument config, AbilityCompile out)
    {
        BsonValue authored = Bson.get(config, "Until");
        if (authored == null || authored.isNull()) return NONE;

        String order = Bson.str(config, "Order", null);
        if (order != null && !order.isEmpty())
        {
            out.error("Until", "cannot be used with an Order — a stop is about the thing the sweep"
                + " reached FIRST, and an ordered cap does not know what that was until it has seen"
                + " everything. Drop the Order and let the source's own order stand");
            return NONE;
        }
        return all(authored, "Until", out);
    }

    private static boolean items(@Nullable BsonDocument config, QueryKind kind, AbilityCompile out)
    {
        if (!Bson.has(config, "Items")) return false;
        if (kind != QueryKind.ENTITY)
        {
            out.error("Items", "is an entity question — a dropped item is an entity, so a block"
                + " sweep has nothing to include or exclude by it");
            return false;
        }
        return Bson.bool(config, "Items", false);
    }

    /** A bare duration, or {@code {"For": ..., "Key": ...}}. */
    @Nullable
    private static Value once(@Nullable BsonDocument config, QueryKind kind, AbilityCompile out)
    {
        BsonValue authored = Bson.get(config, "Once");
        if (authored == null || authored.isNull()) return null;

        if (kind != QueryKind.ENTITY)
        {
            out.error("Once", "is an entity question — a block sweep walks each position once by"
                + " construction, and a volume that wants to skip what it already changed asks the"
                + " world what is there now");
            return null;
        }

        BsonValue duration = Bson.isScalar(authored) ? authored : Bson.get(Bson.asDoc(authored), "For");
        if (duration == null || duration.isNull())
        {
            out.error("Once", "needs a duration in seconds — write it bare (\"Once\": 1.4) or as"
                + " { \"For\": \"@Strike\" }");
            return null;
        }
        return out.value(duration, "Collect.Once", 0.0f);
    }

    /** Interned in {@code AbilityRefs.KEYS}, shared with hold keys and spawn groups. */
    private static int onceKey(@Nullable BsonDocument config)
    {
        BsonValue authored = Bson.get(config, "Once");
        if (authored == null || authored.isNull() || Bson.isScalar(authored)) return 0;

        return AbilityRefs.KEYS.intern(Bson.str(Bson.asDoc(authored), "Key", ""));
    }

    /** A bare condition or a list of them. */
    private static Predicate[] all(@Nullable BsonValue authored, String field, AbilityCompile out)
    {
        List<BsonValue> entries = Bson.asList(authored);
        if (entries.isEmpty()) return NONE;

        Predicate[] guards = new Predicate[entries.size()];
        for (int i = 0; i < entries.size(); i++)
            guards[i] = out.predicate(entries.get(i), field);
        return guards;
    }

    private static QueryOrder order(@Nullable BsonDocument config, QueryKind kind, AbilityCompile out)
    {
        String authored = Bson.str(config, "Order", null);
        if (authored == null || authored.isEmpty()) return QueryOrder.SOURCE;

        QueryOrder order = QueryOrder.of(authored);
        if (order == null)
        {
            out.error("Order", "'" + authored + "' is not an order; write one of " + QueryOrder.spellings());
            return QueryOrder.SOURCE;
        }
        if (order.sorts() && kind != QueryKind.ENTITY)
        {
            out.error("Order", "only entities can be ordered — sorting a volume of blocks means"
                + " holding every position it walked, which is what a Limit on one exists to avoid");
            return QueryOrder.SOURCE;
        }
        return order;
    }

    private static boolean sight(@Nullable BsonDocument config, QueryKind kind, AbilityCompile out)
    {
        if (!Bson.has(config, "LineOfSight")) return true;
        if (kind != QueryKind.ENTITY)
        {
            out.error("LineOfSight", "is an entity question; a block sweep already knows what it"
                + " walked, and testing sight per position is a raycast per block");
            return true;
        }
        return Bson.bool(config, "LineOfSight", true);
    }

    // ======================== RUNTIME ========================
    /** 0 for uncapped. Resolve once per sweep, not per candidate. */
    public int limit(AbilityContext ctx)
    {
        if (this.limit == null) return 0;
        int resolved = Math.round(this.limit.get(ctx));
        return resolved <= 0 ? 0 : resolved;
    }

    public QueryOrder order() {
        return this.order;
    }

    public boolean items() {
        return this.items;
    }

    public boolean lineOfSight() {
        return this.lineOfSight;
    }

    /** Whether a candidate is taken: not struck ({@code Once}), all {@code Where}, not all {@code Unless}. */
    public boolean test(AbilityContext ctx, @Nullable Ref<EntityStore> candidate)
    {
        if (this.once != null && candidate != null && struck(ctx, candidate)) return false;

        for (Predicate guard : this.where)
        {
            if (!guard.test(ctx, candidate)) return false;
        }
        if (this.unless.length == 0) return true;

        for (Predicate guard : this.unless)
        {
            if (!guard.test(ctx, candidate)) return true;
        }
        return false;
    }

    // ======================== UNTIL ========================
    /** Whether the candidate just taken ends the sweep (any {@code Until} matches). */
    public boolean stops(AbilityContext ctx, @Nullable Ref<EntityStore> candidate)
    {
        for (Predicate stop : this.until)
        {
            if (stop.test(ctx, candidate)) return true;
        }
        return false;
    }

    public boolean hasUntil() {
        return this.until.length > 0;
    }

    // ======================== ONCE ========================
    public boolean hasOnce() {
        return this.once != null;
    }

    private boolean struck(AbilityContext ctx, Ref<EntityStore> candidate)
    {
        ConstructEntity construct = ctx.getComponent(ctx.getCasterRef(), ConstructEntity.getComponentType());
        return construct != null && construct.hasStruck(candidate, this.onceKey, ctx.tick());
    }

    /**
     * Records a {@code Once} body as taken. Must be called on the actual take, not from {@link #test}:
     * a passing candidate can still be dropped later (sight, ordered cap). No-op when the sweeper is not
     * a construct.
     */
    public void take(AbilityContext ctx, @Nullable Ref<EntityStore> candidate)
    {
        if (this.once == null || candidate == null) return;

        ConstructEntity construct = ctx.getComponent(ctx.getCasterRef(), ConstructEntity.getComponentType());
        if (construct == null) return;

        int ticks = Math.round(this.once.get(ctx) * Math.max(1, ctx.tps()));
        if (ticks <= 0) return;

        construct.strike(candidate, this.onceKey, ctx.tick(), ticks);
    }
}
