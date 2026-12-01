package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.IntArrayCodec;
import com.hypixel.hytale.codec.util.RawJsonReader;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.bson.BsonValue;

import java.io.IOException;

/**
 * One entry of {@code "Leveling": { "OnLevelUp": [...] }} — actions that run when the ability
 * gains a level, optionally gated to only certain levels:
 *
 * <pre>
 * "Leveling": {
 *   "XpToNext": "100 * level",
 *   "OnLevelUp": [
 *     { "Actions": [ { "Type": "PlaySound", "Sound": "levelup" } ] },
 *     { "At": 5, "Actions": [ { "Type": "LearnAbility", "Ability": "blue_maximum" } ] },
 *     { "At": [3, 6, 9], "Actions": [ ... ] },
 *     { "AtLeast": 5, "AtMost": 9, "Actions": [ ... ] }
 *   ]
 * }
 * </pre>
 *
 * <p>An ungated entry runs on EVERY level gain. {@code "At"} names exact level(s) — a bare
 * number or an array; {@code "AtLeast"}/{@code "AtMost"} bound a range (either may stand
 * alone). All authored gates must pass, and they test the level being GAINED, not the level
 * the ability had.
 *
 * <p><b>Multi-level grants replay per level.</b> One XP grant can cross several levels at
 * once (2 → 5); the hooks run once for each level crossed, in order, with {@code level} in
 * expressions set to that level — so an {@code "At": 3} entry still fires inside a jump that
 * flew past 3, and an ungated entry runs three times rather than swallowing two levels.
 *
 * <p>These are HOOK actions, not a cast: they run on the learner with no targets, no
 * cooldown/cost gate and no timeline. Anything that needs the full cast machinery should
 * stay an {@code OnLevelUp} trigger on the ability instead.
 */
public final class LevelHookDef
{
    private static final int[] NO_LEVELS = new int[0];

    /**
     * {@code "At"} accepts a bare number as well as an array, so the common single-level gate
     * reads {@code "At": 5} rather than {@code "At": [5]}. Element reads are lenient about the
     * numeric BSON type for the same reason {@code LenientLongArrayCodec} is.
     */
    private static final class LevelsCodec extends IntArrayCodec
    {
        static final LevelsCodec INSTANCE = new LevelsCodec();

        @Override
        public int[] decode(BsonValue bsonValue, ExtraInfo extraInfo)
        {
            if (bsonValue.isNumber()) return new int[]{bsonValue.asNumber().intValue()};
            org.bson.BsonArray array = bsonValue.asArray();
            int[] levels = new int[array.size()];
            for (int i = 0; i < levels.length; i++)
                levels[i] = array.get(i).asNumber().intValue();

            return levels;
        }

        @Override
        public int[] decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException
        {
            reader.consumeWhiteSpace();
            if (reader.peekFor('[')) return super.decodeJson(reader, extraInfo);
            return new int[]{reader.readIntValue()};
        }
    }

    public static final BuilderCodec<LevelHookDef> CODEC = BuilderCodec.builder(LevelHookDef.class, LevelHookDef::new)
        .append(new KeyedCodec<>("At", LevelsCodec.INSTANCE), (d, v) -> d.at = v != null ? v : NO_LEVELS, d -> d.at)
        .documentation("Exact level(s) this entry fires at — a number or an array. Omitted = any level.").add()
        .append(new KeyedCodec<>("AtLeast", Codec.INTEGER), (d, v) -> d.atLeast = v != null ? v : 0, d -> d.atLeast)
        .documentation("Lowest level this entry fires at (inclusive); 0 = no lower bound.").add()
        .append(new KeyedCodec<>("AtMost", Codec.INTEGER), (d, v) -> d.atMost = v != null ? v : 0, d -> d.atMost)
        .documentation("Highest level this entry fires at (inclusive); 0 = no upper bound.").add()
        .append(new KeyedCodec<>("Actions", ActionList.CODEC), (d, v) -> d.actions = v, d -> d.actions)
        .documentation("Actions to run on the learner when a gained level matches this entry's gate.").add()
        .build();

    private int[] at = NO_LEVELS;
    private int atLeast;
    private int atMost;
    private ActionList actions = ActionList.EMPTY;

    public void link(LinkContext ctx, int index)
    {
        ctx.push("[" + index + "]");
        if (actions == null) actions = ActionList.EMPTY;
        if (actions.isEmpty()) ctx.error("OnLevelUp entry needs \"Actions\"");
        for (int level : at)
            if (level < 1 || level > ctx.maxLevel())
                ctx.error("\"At\" level " + level + " is outside the ability's 1.." + ctx.maxLevel() + " range");

        if (atLeast < 0) ctx.error("\"AtLeast\" cannot be negative");
        if (atMost < 0) ctx.error("\"AtMost\" cannot be negative");
        if (atLeast > 0 && atMost > 0 && atMost < atLeast)
            ctx.error("\"AtMost\" (" + atMost + ") is below \"AtLeast\" (" + atLeast + ") — the entry could never fire");

        actions.link(ctx, "Actions");
        ctx.pop();
    }

    public void compile(ProgramBuilder builder) {
        actions.compile(builder);
    }

    /** The compiled form; the bounds become a plain range so the runtime match is int compares. */
    public AbilityProgram.LevelHook compiled()
    {
        return new AbilityProgram.LevelHook(at, atLeast > 0 ? atLeast : 1,
            atMost > 0 ? atMost : Integer.MAX_VALUE, actions);
    }

    // ---- code-authoring conveniences (mirror the codec fields) --------------

    /** Fires on every level gain. */
    public static LevelHookDef of(Action... actions)
    {
        LevelHookDef def = new LevelHookDef();
        def.actions = ActionList.of(actions);
        return def;
    }

    /** Fires only when one of {@code levels} is reached. */
    public LevelHookDef at(int... levels)
    {
        this.at = levels != null ? levels : NO_LEVELS;
        return this;
    }

    public LevelHookDef atLeast(int level)
    {
        this.atLeast = level;
        return this;
    }

    public LevelHookDef atMost(int level)
    {
        this.atMost = level;
        return this;
    }
}
