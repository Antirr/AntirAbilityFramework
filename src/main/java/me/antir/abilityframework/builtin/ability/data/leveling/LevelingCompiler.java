package me.antir.abilityframework.builtin.ability.data.leveling;

import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.Names;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the authored {@code "Leveling"} block into a {@link Leveling}.
 *
 * <pre>{@code
 * "MaxLevel": 10,
 * "Leveling": {
 *   "XpToNext": "100 + 50 * Level",
 *   "Experience": [
 *     { "On": "Cast",    "Amount": 2 },
 *     { "On": "Dealt",   "Amount": 0.25 },
 *     { "On": "Killed",  "Amount": 15 },
 *     { "On": "Damaged", "Amount": 0.1 },
 *     { "On": "Killed",  "Amount": 5, "To": "Limitless" },
 *     { "On": "LevelUp", "Amount": 40, "To": "Limitless" }
 *   ],
 *   "OnLevelUp": [
 *     { "Do": [ { "Notify": { "Text": "Your technique deepens." } } ] },
 *     { "At": 5, "Do": [ { "Sound": { "Sound": "Ability_Mastery" } } ] }
 *   ],
 *   "OnLevelDown": [
 *     { "At": 5, "Do": [ { "Modifier": { "Source": "Mastery", "Match": "#Domain_Field/*", "Clear": true } } ] }
 *   ],
 *   "OnLearned": [ { "Hud": "ArcaneRct" } ],
 *   "OnRevoked": [ { "Hud": { "Id": "ArcaneRct", "Remove": true } } ]
 * }
 * }</pre>
 *
 * <ul>
 * <li>{@code XpToNext}: scalar, per-level array or formula, baked per level at load.</li>
 * <li>{@code Experience}: {@link XpTap} entries.</li>
 * <li>{@code OnLevelUp}/{@code OnLevelDown}: {@link LevelHook} entries. OnLevelDown is authored, not
 *     derived; scaled numbers follow the level on their own.</li>
 * <li>{@code OnLearned}/{@code OnRevoked}: bare instruction lists (no {@code At}).</li>
 * <li>{@code MaxLevel} stays at the file head: values are baked against it before this block is
 *     read. A cap above one with no curve means levelled by other means (tree, quest, command).</li>
 * <li>A bad entry is reported and dropped; the rest of the progression still compiles.</li>
 * </ul>
 */
public final class LevelingCompiler
{
    /** The tag every experience amount carries. */
    public static final String TAG = "Experience";

    private LevelingCompiler() {}

    /** Compiles the block, or {@link Leveling#NONE} when there is nothing to compile. */
    public static Leveling compile(@Nullable BsonValue authored, AbilityCompile out, int maxLevel, String field)
    {
        BsonDocument body = Bson.asDoc(authored);
        if (body == null || body.isEmpty()) return Leveling.NONE;

        float[] toNext = curve(Bson.get(body, "XpToNext"), out, maxLevel, field + "/XpToNext");

        List<XpTap> taps = new ArrayList<>();
        long mask = 0L;
        for (BsonValue entry : Bson.list(body, "Experience"))
        {
            XpTap tap = tap(entry, out, field + "/Experience");
            if (tap == null) continue;
            taps.add(tap);
            mask |= XpKinds.bit(tap.kind());
        }

        List<LevelHook> hooks = new ArrayList<>();
        for (BsonValue entry : Bson.list(body, "OnLevelUp"))
        {
            LevelHook hook = hook(entry, out, maxLevel, field + "/OnLevelUp");
            if (hook != null) hooks.add(hook);
        }

        List<LevelHook> downHooks = new ArrayList<>();
        for (BsonValue entry : Bson.list(body, "OnLevelDown"))
        {
            LevelHook hook = hook(entry, out, maxLevel, field + "/OnLevelDown");
            if (hook != null) downHooks.add(hook);
        }

        ActionList onLearned = Bson.has(body, "OnLearned")
            ? out.block(Bson.get(body, "OnLearned"), field + "/OnLearned") : ActionList.EMPTY;
        ActionList onRevoked = Bson.has(body, "OnRevoked")
            ? out.block(Bson.get(body, "OnRevoked"), field + "/OnRevoked") : ActionList.EMPTY;

        // Unspendable XP is almost certainly a missing MaxLevel. Taps are dropped so they stay out of
        // the process-wide reject mask.
        if (!taps.isEmpty() && (maxLevel <= 1 || toNext == null))
        {
            out.error(field, maxLevel <= 1
                ? "declares Experience but no MaxLevel above 1, so nothing it earns can ever be spent"
                : "declares Experience but no XpToNext, so nothing it earns can ever be spent");
            taps.clear();
            mask = 0L;
        }

        Leveling leveling = new Leveling(maxLevel, toNext,
            taps.toArray(XpTap.EMPTY_ARRAY), mask, hooks.toArray(LevelHook.EMPTY_ARRAY),
            downHooks.toArray(LevelHook.EMPTY_ARRAY), onLearned, onRevoked);
        return leveling.isEmpty() ? Leveling.NONE : leveling;
    }

    // ======================== THE CURVE ========================
    /**
     * Bakes {@code XpToNext} into one entry per level. A curve reading anything unknown at load is
     * refused rather than flattened.
     *
     * @return the table, or null when nothing was authored
     */
    @Nullable
    private static float[] curve(@Nullable BsonValue authored, AbilityCompile out, int maxLevel, String field)
    {
        if (authored == null || authored.isNull()) return null;

        Value value = out.value(authored, field, 0.0f, TAG, "Curve");
        if (!value.isBaked())
        {
            out.error(field, "an experience curve is resolved at load, so it may only read the level,"
                + " a param and a constant — not " + value.stage + "-stage terms");
            return null;
        }

        float[] table = new float[Math.max(1, maxLevel)];
        for (int level = 1; level <= table.length; level++)
        {
            float needed = value.bakedAt(level);
            // The last entry is never read, so an array one short of the cap is fine.
            if (needed <= 0.0f && level < table.length)
            {
                out.error(field, "is " + needed + " at level " + level
                    + "; a level that costs nothing would be crossed instantly and forever");
                return null;
            }
            table[level - 1] = needed;
        }
        return table;
    }

    // ======================== TAPS ========================
    @Nullable
    private static XpTap tap(@Nullable BsonValue authored, AbilityCompile out, String field)
    {
        BsonDocument config = Bson.asDoc(authored);
        if (config == null)
        {
            out.error(field, "an experience source is an object — { \"On\": \"Killed\", \"Amount\": 10 }");
            return null;
        }

        String on = Bson.str(config, "On", "");
        if (on == null || on.isEmpty())
        {
            out.error(field, "an experience source names the moment it earns at under \"On\"");
            return null;
        }

        // idOf, not intern: a typo must not mint a kind nothing raises.
        int kind = XpKinds.idOf(on);
        if (kind == Names.UNKNOWN)
        {
            out.error(field, "'" + on + "' is not an experience moment; the framework raises Cast,"
                + " Dealt, Damaged, Killed, Died and LevelUp, and a plugin may add its own");
            return null;
        }

        String to = Bson.str(config, "To", "");
        if (to == null) to = "";

        if (kind == XpKinds.LEVEL_UP && to.isEmpty())
        {
            out.error(field, "a LevelUp source must redirect with \"To\" — an ability paying its own"
                + " level-up into itself is a loop that levels it to the cap in one grant");
            return null;
        }

        boolean attributable = XpKinds.isAttributable(kind);
        String by = Bson.str(config, "By", "");
        boolean anySource = !attributable;
        if (by != null && !by.isEmpty())
        {
            if ("Any".equalsIgnoreCase(by)) anySource = true;
            else if ("This".equalsIgnoreCase(by))
            {
                if (!attributable)
                {
                    out.error(field, "\"By\": \"This\" means nothing on " + on + " — nothing about that"
                        + " moment names one of your abilities, so the source would never fire");
                    return null;
                }
                anySource = false;
            }
            else
            {
                out.error(field + "/By", "'" + by + "' is not a source; write \"This\" or \"Any\"");
                return null;
            }
        }

        Value amount = out.value(Bson.get(config, "Amount"), field + "." + on + ".Amount", 0.0f, TAG, on);
        if (!amount.isBaked())
        {
            out.error(field + "/Amount", "an experience amount is resolved without a cast — the moment"
                + " it fires at may be a hit or a death, with no program running — so it may only read"
                + " the level, a param and a constant, not " + amount.stage + "-stage terms");
            return null;
        }

        boolean perHit = Bson.bool(config, "PerHit", false);
        if (perHit && !XpKinds.isScaled(kind))
        {
            out.error(field + "/PerHit", "means nothing on " + on + " — that moment carries no"
                + " magnitude, so its amount is already flat");
            return null;
        }

        return new XpTap(kind, amount, perHit, anySource, to);
    }

    // ======================== HOOKS ========================
    @Nullable
    private static LevelHook hook(@Nullable BsonValue authored, AbilityCompile out, int maxLevel, String field)
    {
        BsonDocument config = Bson.asDoc(authored);
        if (config == null || !Bson.has(config, "Do"))
        {
            out.error(field, "a level hook entry holds its instructions under \"Do\"");
            return null;
        }

        int at = Bson.i(config, "At", LevelHook.EVERY_LEVEL);
        if (at > maxLevel)
        {
            out.error(field, "is gated at level " + at + ", past this ability's MaxLevel of "
                + maxLevel + ", so it can never run");
            return null;
        }

        String where = field + (at == LevelHook.EVERY_LEVEL ? "/Do" : "/" + at + "/Do");
        return new LevelHook(at, out.block(Bson.get(config, "Do"), where));
    }
}
