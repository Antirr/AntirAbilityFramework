package me.antir.abilityframework.builtin.ability.data.mod;

import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.data.Tags;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Which abilities a mod may reach. Tested once per (mod, ability) at load and folded into
 * {@code ModRegistry}'s per-ability lists.
 *
 * <pre>
 *   "Targets": "#*"                              every compiled ability
 *   "Targets": "Fire_Ball"                       one ability
 *   "Targets": [ "Fire_Ball", "Ice_Lance" ]      a list of ids
 *   "Targets": { "All": [ "Melee", "Fire" ] }    abilities carrying every listed tag
 *   "Targets": { "Ids": [ … ], "Any": [ … ] }    those ids, or anything carrying any listed tag
 * </pre>
 *
 * <p>{@code Ids}, {@code All} and {@code Any} are OR-ed. Tags are the base ability's as its file
 * declares them; a patch's retagging never affects eligibility.
 */
public final class ModTargets
{
    /** Reaches nothing; a load error upstream. */
    public static final ModTargets NONE = new ModTargets(false, new String[0], Tags.EMPTY, Tags.EMPTY);

    public static final String EVERYTHING = "#*";

    private final boolean everything;
    private final String[] ids;
    private final Tags all;
    private final Tags any;

    private ModTargets(boolean everything, String[] ids, Tags all, Tags any)
    {
        this.everything = everything;
        this.ids = ids;
        this.all = all;
        this.any = any;
    }

    // ======================== AUTHORING ========================
    /**
     * Reads the authored {@code Targets} value. Tags are interned here at load, because
     * {@link Tags#intern} takes the engine's global write lock.
     */
    public static ModTargets compile(@Nullable BsonValue authored, List<String> errors)
    {
        if (authored == null || authored.isNull())
        {
            errors.add("Targets: a mod names the abilities it may reach — an id, a list of ids,"
                + " { \"All\": [ … ] }, or \"" + EVERYTHING + "\" for every one of them");
            return NONE;
        }

        BsonDocument config = Bson.asDoc(authored);
        if (config == null) return fromIds(Bson.asList(authored), errors);

        List<BsonValue> ids = Bson.has(config, "Ids") ? Bson.list(config, "Ids") : List.of();
        String[] names = names(ids);
        Tags all = Tags.of(Bson.strings(config, "All").toArray(new String[0]));
        Tags any = Tags.of(Bson.strings(config, "Any").toArray(new String[0]));

        boolean everything = false;
        for (String name : names)
        {
            if (EVERYTHING.equals(name)) everything = true;
        }

        if (!everything && names.length == 0 && all.isEmpty() && any.isEmpty())
        {
            errors.add("Targets: names neither an Id nor a tag, so it can never reach an ability");
            return NONE;
        }
        return new ModTargets(everything, everything ? new String[0] : names, all, any);
    }

    private static ModTargets fromIds(List<BsonValue> authored, List<String> errors)
    {
        String[] names = names(authored);
        for (String name : names)
        {
            if (EVERYTHING.equals(name)) return new ModTargets(true, new String[0], Tags.EMPTY, Tags.EMPTY);
        }
        if (names.length == 0)
        {
            errors.add("Targets: is empty, so it can never reach an ability");
            return NONE;
        }
        return new ModTargets(false, names, Tags.EMPTY, Tags.EMPTY);
    }

    private static String[] names(List<BsonValue> authored)
    {
        List<String> out = new ArrayList<>(authored.size());
        for (BsonValue value : authored)
        {
            String spelling = Bson.asString(value);
            if (spelling != null && !spelling.isEmpty()) out.add(spelling);
        }
        return out.toArray(new String[0]);
    }

    // ======================== MATCHING ========================
    /** Whether this reaches an ability. Load time only. */
    public boolean reaches(ProgramRegistry.Compiled ability)
    {
        if (this.everything) return true;

        String id = ability.abilityId();
        for (String named : this.ids)
        {
            if (named.equals(id)) return true;
        }

        // An empty All must not match everything, or every id-scoped mod would be global.
        IntSet tags = ability.tags();
        if (!this.all.isEmpty() && this.all.containedBy(tags)) return true;
        return !this.any.isEmpty() && this.any.containsAny(tags);
    }

    public boolean isEmpty() {
        return !this.everything && this.ids.length == 0 && this.all.isEmpty() && this.any.isEmpty();
    }

    @Override
    public String toString()
    {
        if (this.everything) return EVERYTHING;

        StringBuilder out = new StringBuilder();
        if (this.ids.length > 0) out.append(Arrays.toString(this.ids));
        if (!this.all.isEmpty()) out.append(out.length() > 0 ? " or all" : "all").append(this.all);
        if (!this.any.isEmpty()) out.append(out.length() > 0 ? " or any" : "any").append(this.any);
        return out.length() > 0 ? out.toString() : "nothing";
    }
}
