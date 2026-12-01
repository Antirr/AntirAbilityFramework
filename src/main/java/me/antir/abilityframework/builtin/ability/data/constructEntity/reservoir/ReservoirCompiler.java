package me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir;

import me.antir.abilityframework.builtin.ability.components.constructEntities.Reservoir;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * Compiles an authored {@code Reservoir} block into a {@link ReservoirDefinition} at load.
 *
 * <pre>
 * "Reservoir": {
 *   "Max":           "120 + 10 * Level",  // resolved against the SPAWNER, then stamped
 *   "RatePerSecond": -2.0,                // flat; negative drains. Ignored when Bands is present
 *   "Bands": [                            // piecewise by VALUE, highest Above first
 *     { "Above": 60, "RatePerSecond": -1.0 },
 *     { "Above":  0, "RatePerSecond": -4.0 }
 *   ],
 *   "OnThreshold": [
 *     { "At": 30, "Falling": true, "Do": [ … ] }
 *   ],
 *   "OnEmpty":     "End",                 // None (default), End, Hold
 *   "StartPaused": true                   // a dome does not pay for its own construction
 * }
 * </pre>
 */
public final class ReservoirCompiler
{
    private static final Set<String> KNOWN = Set.of(
        "Max", "RatePerSecond", "Bands", "OnThreshold", "OnEmpty", "StartPaused");

    private static final Set<String> BAND_KEYS = Set.of("Above", "RatePerSecond");

    private static final Set<String> THRESHOLD_KEYS = Set.of("At", "Falling", "Do");

    private ReservoirCompiler() {}

    /** Compiles on the caller's open compiler, keeping the host construct's param scope. */
    @Nullable
    public static ReservoirDefinition compile(String name, @Nullable BsonValue authored, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(authored);
        if (config == null)
        {
            out.error("Reservoir", "is an object — see Max, RatePerSecond, Bands, OnEmpty");
            return null;
        }

        for (String key : config.keySet())
        {
            if (KNOWN.contains(key) || Bson.isComment(key)) continue;
            out.error(key, "is not something a reservoir declares — see Max, RatePerSecond, Bands,"
                + " OnThreshold, OnEmpty, StartPaused");
        }

        if (!Bson.has(config, "Max"))
        {
            out.error("Max", "a reservoir needs a ceiling — without one there is nothing to be a share of");
            return null;
        }

        out.push("Reservoir");
        try
        {
            Value max = out.value(Bson.get(config, "Max"), "Max", 0.0f);
            float flat = Bson.f(config, "RatePerSecond", 0.0f);
            RateBand[] bands = readBands(Bson.get(config, "Bands"), out);

            if (bands.length > 0 && Bson.has(config, "RatePerSecond"))
            {
                out.error("RatePerSecond", "is ignored when Bands is present — a flat rate and a"
                    + " piecewise one are two answers to the same question; delete one");
            }

            byte onEmpty = parseOnEmpty(Bson.str(config, "OnEmpty", null), out);
            boolean startPaused = Bson.bool(config, "StartPaused", false);

            // Detached: the watcher runs these on Program.EMPTY.
            out.beginDetached();
            Threshold[] thresholds;
            try
            {
                thresholds = readThresholds(Bson.get(config, "OnThreshold"), out);
            }
            finally
            {
                out.endDetached();
            }

            if (bands.length == 0 && flat == 0.0f && thresholds.length == 0 && onEmpty == Reservoir.ON_EMPTY_NONE)
            {
                // Usually a misspelled rate key.
                out.error("Reservoir", "declares no rate, no thresholds and no OnEmpty — nothing would"
                    + " ever change it or read it; use Params for a plain stamped number");
            }

            return new ReservoirDefinition(name, ReservoirDefs.id(name), max, flat, bands,
                thresholds, onEmpty, startPaused);
        }
        finally
        {
            out.pop();
        }
    }

    /** Reads the bands, sorted highest {@code Above} first (the order the lookup walks), whatever the file order. */
    private static RateBand[] readBands(@Nullable BsonValue authored, AbilityCompile out)
    {
        List<BsonValue> rows = Bson.asList(authored);
        if (rows.isEmpty()) return RateBand.EMPTY_ARRAY;

        List<RateBand> compiled = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++)
        {
            BsonDocument row = Bson.asDoc(rows.get(i));
            if (row == null)
            {
                out.error("Bands[" + i + "]", "expects an object with an Above and a RatePerSecond");
                continue;
            }

            for (String key : row.keySet())
            {
                if (BAND_KEYS.contains(key) || Bson.isComment(key)) continue;
                out.error("Bands[" + i + "]." + key, "is not something a band declares — see Above,"
                    + " RatePerSecond");
            }

            if (!Bson.has(row, "RatePerSecond"))
            {
                out.error("Bands[" + i + "].RatePerSecond", "a band without a rate is a threshold"
                    + " that does nothing — see OnThreshold");
                continue;
            }

            compiled.add(new RateBand(Bson.f(row, "Above", 0.0f),
                Bson.f(row, "RatePerSecond", 0.0f)));
        }

        RateBand[] out2 = compiled.toArray(RateBand.EMPTY_ARRAY);
        Arrays.sort(out2, (a, b) -> Float.compare(b.above(), a.above()));
        return out2;
    }

    private static Threshold[] readThresholds(@Nullable BsonValue authored, AbilityCompile out)
    {
        List<BsonValue> rows = Bson.asList(authored);
        if (rows.isEmpty()) return Threshold.EMPTY_ARRAY;

        List<Threshold> compiled = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++)
        {
            BsonDocument row = Bson.asDoc(rows.get(i));
            if (row == null)
            {
                out.error("OnThreshold[" + i + "]", "expects an object with an At and a Do");
                continue;
            }

            for (String key : row.keySet())
            {
                if (THRESHOLD_KEYS.contains(key) || Bson.isComment(key)) continue;
                out.error("OnThreshold[" + i + "]." + key, "is not something a threshold declares —"
                    + " see At, Falling, Do");
            }

            ActionList actions = out.block(Bson.get(row, "Do"), "OnThreshold[" + i + "].Do");
            if (actions.isEmpty())
            {
                out.error("OnThreshold[" + i + "].Do", "a crossing with nothing to run is a mark"
                    + " nobody reads");
                continue;
            }

            compiled.add(new Threshold(Bson.f(row, "At", 0.0f),
                Bson.bool(row, "Falling", true), actions));
        }
        return compiled.toArray(Threshold.EMPTY_ARRAY);
    }

    private static byte parseOnEmpty(@Nullable String name, AbilityCompile out)
    {
        if (name == null || name.isEmpty()) return Reservoir.ON_EMPTY_NONE;
        return switch (name)
        {
            case "None" -> Reservoir.ON_EMPTY_NONE;
            case "End", "Despawn" -> Reservoir.ON_EMPTY_END;
            case "Hold", "Suspend" -> Reservoir.ON_EMPTY_HOLD;
            default ->
            {
                out.error("OnEmpty", "'" + name + "' is not one of None, End, Hold");
                yield Reservoir.ON_EMPTY_NONE;
            }
        };
    }
}
