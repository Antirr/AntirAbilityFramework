package me.antir.abilityframework.builtin.ability.data.reaction;

import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.program.AbilityCompiler;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.asset.ReactionAsset;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Compiles reaction documents into {@link ReactionDef}s at load.
 *
 * <pre>
 * {
 *   "On":       "Damaged",          // the signal answered ("When" also works)
 *   "Cause":    "CursedTrait",      // only hits of this cause or a sub-cause; absent = any
 *   "Who":      "Nature.Icy",       // who this is true of; required ("1" = everybody)
 *   "Priority": 10,                 // higher runs first; absent = 0
 *   "Params":   { "Ward": 1.5 },    // formula shorthands for this file
 *   "Do":       [ ... ]             // an ordinary action list ("Then" also works)
 * }
 * </pre>
 *
 * <p>{@code Who} is required because a file with none would apply to every entity. It compiles to the
 * body's leading {@code Require}. Per-cast numbers belong on a marker, testable via {@code Marker.<Id>}.
 */
public final class ReactionCompiler
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final Set<String> KNOWN = Set.of(
        "On", "When", "Cause", "Who", "Priority", "Params", "Do", "Then", "MaxLevel",
        // Asset pipeline keys.
        "Id", "Parent", "Abstract", "DisplayName", "Description");

    private ReactionCompiler() {}

    /** Compiles and publishes every reaction file; returns the definition count. */
    public static int compileAll(Collection<ReactionAsset> assets)
    {
        List<ReactionDef> compiled = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int failed = 0;

        for (ReactionAsset asset : assets)
        {
            if (asset == null || asset.getId() == null || asset.getId().isEmpty() || asset.isAbstract()) continue;

            errors.clear();
            ReactionDef def = compile(asset.getId(), asset.getBody(), errors);
            if (!errors.isEmpty())
            {
                failed++;
                for (String error : errors)
                    LOGGER.atWarning().log("reaction '%s': %s", asset.getId(), error);
            }
            if (def != null) compiled.add(def);
        }

        ReactionIndex.install(compiled);
        LOGGER.atInfo().log("ability: compiled %d reactions (%d had errors)", compiled.size(), failed);
        return compiled.size();
    }

    /** @return the definition, or null with a reason added to {@code errors} */
    @Nullable
    public static ReactionDef compile(String name, @Nullable BsonDocument body, List<String> errors)
    {
        if (body == null || body.isEmpty())
        {
            errors.add("is empty — a reaction needs at least On, Who and Do");
            return null;
        }

        for (String key : body.keySet())
        {
            if (KNOWN.contains(key) || Bson.isComment(key)) continue;
            errors.add("'" + key + "' is not something a reaction declares — see On, Cause, Who, Priority, Do");
        }

        // ======================== WHAT IT ANSWERS ========================
        String signalName = Bson.str(body, "On", null);
        if (signalName == null) signalName = Bson.str(body, "When", null);
        if (signalName == null || signalName.isEmpty())
        {
            errors.add("needs \"On\": the signal it answers, like \"Damaged\"");
            return null;
        }
        // Interned, so a reaction may name a host signal before anything has raised it.
        int signalId = MarkerSignal.intern(signalName);

        String causeId = Bson.str(body, "Cause", null);
        int priority = Bson.i(body, "Priority", 0);
        int maxLevel = Math.max(1, Bson.i(body, "MaxLevel", 1));

        // ======================== WHO IT IS TRUE OF ========================
        BsonValue who = Bson.get(body, "Who");
        if (who == null || Bson.asList(who).isEmpty())
        {
            errors.add("needs \"Who\": the condition that makes this true of an entity, like"
                + " \"Marker.Blooming\" or \"Nature.Icy\". A reaction file is carried by nobody, so"
                + " without one it would answer for every entity in the world; write \"Who\": \"1\""
                + " if that is genuinely what you mean");
            return null;
        }

        // ======================== THE BODY ========================
        String block = Bson.has(body, "Do") ? "Do" : "Then";
        List<BsonValue> instructions = Bson.list(body, block);
        if (instructions.isEmpty())
        {
            errors.add("needs \"Do\": what it actually does");
            return null;
        }

        Program program = AbilityCompiler.compileProgram("Reaction/" + name, maxLevel,
            Bson.doc(body, "Params"), guarded(who, instructions), null, block, errors);
        if (program.isEmpty()) return null;

        return new ReactionDef(name, signalId, causeId, priority, program);
    }

    /** Prepends {@code Who} as a {@code Require}; a list form already yields one guard per entry. */
    private static BsonArray guarded(BsonValue who, List<BsonValue> instructions)
    {
        BsonArray out = new BsonArray(instructions.size() + 1);
        out.add(new BsonDocument("Require", who));
        out.addAll(instructions);
        return out;
    }
}
