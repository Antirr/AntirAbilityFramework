package me.antir.abilityframework.builtin.ability.data.marker;

import com.hypixel.hytale.logger.HytaleLogger;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import me.antir.abilityframework.builtin.ability.data.program.AbilityCompiler;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.asset.MarkerAsset;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles a marker document (an {@code Ability/Markers/*.json} file or an inline {@code Mark}) into a
 * {@link MarkerDef}, once at load. Unknown top-level keys are diagnostics.
 *
 * <pre>
 * {
 *   "Duration": 0.2,                 // seconds before it comes off; 0/absent = until removed
 *   "Uses": 1,                       // reactions before it comes off; 0/absent = unlimited
 *   "Persist": false,                // survive a relog
 *   "Focus": false,                  // drop when the placing technique is deselected
 *   "MaxLevel": 1,                   // level range the reactions compile for
 *   "Data":    { "Amp": 1.5 },       // numbers the mark carries, read as $Amp
 *   "Params":  { "Window": 0.2 },    // formula shorthands for reactions, as @Window
 *   "When":    { "Damaged": [ … ] }  // signal name -> action list ("On" is an alias)
 * }
 * </pre>
 */
public final class MarkerCompiler
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final Set<String> KNOWN = Set.of(
        "Duration", "Uses", "Persist", "Focus", "Data", "Params", "When", "On", "MaxLevel",
        // Asset pipeline keys.
        "Id", "Parent", "Abstract", "DisplayName", "Description");

    /** Keys the {@code Mark} verb owns beside an inline definition. */
    private static final Set<String> INLINE_KNOWN = Set.of("Target", "Source");

    private MarkerCompiler() {}

    /**
     * Compiles every marker file and publishes the result.
     *
     * @return how many definitions came out
     */
    public static int compileAll(Collection<MarkerAsset> assets)
    {
        List<MarkerDef> compiled = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int failed = 0;

        for (MarkerAsset asset : assets)
        {
            if (asset == null || asset.getId() == null || asset.getId().isEmpty() || asset.isAbstract()) continue;

            errors.clear();
            MarkerDef def = compile(asset.getId(), asset.getBody(), errors);
            if (!errors.isEmpty())
            {
                failed++;
                for (String error : errors)
                    LOGGER.atWarning().log("marker '%s': %s", asset.getId(), error);
            }
            if (def != null) compiled.add(def);
        }

        MarkerDefs.install(compiled);
        LOGGER.atInfo().log("ability: compiled %d markers (%d had errors)", compiled.size(), failed);
        return compiled.size();
    }

    /**
     * Compiles one marker document; {@code name} is the marker id (file name, or the inline
     * {@code Mark}'s {@code "Id"}).
     *
     * @return the definition; never null
     */
    public static MarkerDef compile(String name, @Nullable BsonDocument body, List<String> errors) {
        return compile(name, body, false, errors);
    }

    /**
     * As above. {@code inline} allows formula {@code Data} entries, which the {@code Mark} resolves;
     * a file's defaults must be plain numbers.
     */
    public static MarkerDef compile(String name, @Nullable BsonDocument body, boolean inline, List<String> errors)
    {
        int id = MarkerDefs.id(name);
        if (body == null) return new MarkerDef(name, id, 0.0f, 0, false, false, null, null, null, null, null);

        for (String key : body.keySet())
        {
            if (KNOWN.contains(key) || Bson.isComment(key)) continue;
            // The Mark verb already diagnosed its own keys.
            if (inline && INLINE_KNOWN.contains(key)) continue;
            errors.add("'" + key + "' is not something a marker declares — see Duration, Uses, Persist, Focus, Data, When");
        }

        float duration = Bson.f(body, "Duration", 0.0f);
        int uses = Bson.i(body, "Uses", 0);
        boolean persist = Bson.bool(body, "Persist", false);
        boolean focused = Bson.bool(body, "Focus", false);
        int maxLevel = Math.max(1, Bson.i(body, "MaxLevel", 1));

        // ======================== DATA ========================
        BsonDocument data = Bson.doc(body, "Data");
        int size = data == null ? 0 : data.size();
        int[] keys = new int[size];
        String[] names = new String[size];
        float[] defaults = new float[size];
        int declared = 0;

        if (data != null)
        {
            for (Map.Entry<String, BsonValue> entry : data.entrySet())
            {
                if (Bson.isComment(entry.getKey())) continue;

                DataKey key = keyFor(entry.getKey(), errors);
                if (key == null) continue;

                keys[declared] = key.id();
                names[declared] = entry.getKey();
                defaults[declared] = Bson.asFloat(entry.getValue(), 0.0f);
                if (!inline && entry.getValue() != null && !entry.getValue().isNumber())
                {
                    errors.add("Data/" + entry.getKey() + ": a marker file's default is a plain number;"
                        + " write a formula at the Mark that applies it, where the caster is in scope");
                }
                declared++;
            }
        }
        if (declared != size)
        {
            keys = java.util.Arrays.copyOf(keys, declared);
            names = java.util.Arrays.copyOf(names, declared);
            defaults = java.util.Arrays.copyOf(defaults, declared);
        }

        // ======================== REACTIONS ========================
        String block = Bson.has(body, "When") ? "When" : "On";
        BsonDocument reacts = Bson.doc(body, block);
        IntArrayList signals = new IntArrayList();
        List<Program> programs = new ArrayList<>();

        if (reacts != null)
        {
            BsonDocument params = Bson.doc(body, "Params");
            for (Map.Entry<String, BsonValue> entry : reacts.entrySet())
            {
                if (Bson.isComment(entry.getKey())) continue;

                Program program = AbilityCompiler.compileProgram("Marker/" + name, maxLevel, params,
                    entry.getValue(), keys, block + "/" + entry.getKey(), errors);
                if (program.isEmpty()) continue;

                signals.add(MarkerSignal.intern(entry.getKey()));
                programs.add(program);
            }
        }

        return new MarkerDef(name, id, duration, uses, persist, focused, keys, names, defaults,
            signals.isEmpty() ? null : signals.toIntArray(),
            programs.isEmpty() ? null : programs.toArray(new Program[0]));
    }

    /**
     * The data key for an authored name, registering a cast-scoped one on first sight. An existing
     * cast key is shared; an existing entity-scoped key is an error, never re-registered.
     */
    @Nullable
    private static DataKey keyFor(String name, List<String> errors)
    {
        DataKey existing = AbilityVocabulary.key(name);
        if (existing == null) return AbilityVocabulary.registerNumberKey(name, DataKey.Scope.CAST, 0.0f, Stage.TICK);

        if (existing.isCast()) return existing;
        errors.add("Data/" + name + ": '" + name + "' is already an entity-scoped data key, so it cannot"
            + " also be a number carried by a mark; give this one another name");
        return null;
    }
}
