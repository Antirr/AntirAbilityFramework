package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

/**
 * Per-ability leveling tuning — the XP curve behind AbilityProgression:
 *
 * <pre>
 * "Leveling": { "XpToNext": "100 * level" }
 * </pre>
 *
 * "XpToNext" is the XP required to advance FROM a level to the next, evaluated at the
 * current level (any ScaledFloat form: constant, array, formula, curve/param ref).
 * Omitted block or field falls back to {@code 100 * level}.
 *
 * <p><b>Experience sources (opt-in):</b> {@code "Experience"} declares HOW the ability
 * earns its own XP — each entry an {@link XpSourceDef} naming a moment (cast, damage
 * dealt/taken, kill, construct hit/kill) and a level-scaled amount. Omitted = the ability
 * only levels through explicit grants (GrantExperience actions, commands, items, plugin
 * API), so a healing or utility ability never levels from incidental combat.
 *
 * <pre>
 * "Leveling": {
 *   "XpToNext": "100 * level",
 *   "Experience": [
 *     { "On": "DealtDamage", "Amount": 0.5 },
 *     { "On": "Kill", "Amount": 10 }
 *   ]
 * }
 * </pre>
 *
 * <p><b>Level-up hooks (opt-in):</b> {@code "OnLevelUp"} declares actions that run on the
 * learner when the ability gains a level, each entry optionally gated to certain levels
 * (see {@link LevelHookDef}). This is the reward/ceremony seam — a sound, a stat modifier,
 * unlocking a sibling ability at level 5 — not an activation; an ability that should CAST
 * itself on level-up keeps using an {@code OnLevelUp} trigger.
 *
 * <pre>
 * "Leveling": {
 *   "OnLevelUp": [
 *     { "Actions": [ { "Type": "PlaySound", "Sound": "levelup" } ] },
 *     { "At": 5, "Actions": [ { "Type": "LearnAbility", "Ability": "blue_maximum" } ] }
 *   ]
 * }
 * </pre>
 */
public final class LevelingDef
{
    public static final String DEFAULT_XP_TO_NEXT = "100 * level";

    private static final XpSourceDef[] NO_SOURCES = new XpSourceDef[0];
    private static final LevelHookDef[] NO_HOOKS = new LevelHookDef[0];

    public static final BuilderCodec<LevelingDef> CODEC = BuilderCodec.builder(LevelingDef.class, LevelingDef::new)
        .append(new KeyedCodec<>("XpToNext", ScaledFloat.CODEC), (d, v) -> d.xpToNext = v, d -> d.xpToNext)
        .documentation("XP required to advance from a level to the next, evaluated at the current level.").add()
        .append(new KeyedCodec<>("Experience", new ArrayCodec<>(XpSourceDef.CODEC, XpSourceDef[]::new)), (d, v) -> d.experience = v != null ? v : NO_SOURCES, d -> d.experience)
        .documentation("Opt-in XP sources: how this ability earns its own experience (see XpSourceDef). " + "Omitted = only explicit grants level it.").add()
        .append(new KeyedCodec<>("OnLevelUp", new ArrayCodec<>(LevelHookDef.CODEC, LevelHookDef[]::new)), (d, v) -> d.onLevelUp = v != null ? v : NO_HOOKS, d -> d.onLevelUp)
        .documentation("Actions run on the learner when this ability gains a level, each entry optionally gated "
                + "to certain levels (see LevelHookDef). A multi-level grant replays them per level crossed.").add()
        .build();

    private ScaledFloat xpToNext;
    private XpSourceDef[] experience = NO_SOURCES;
    private LevelHookDef[] onLevelUp = NO_HOOKS;

    public void link(LinkContext ctx)
    {
        ctx.push("Leveling");
        if (xpToNext == null) xpToNext = ScaledFloat.ofExpression(DEFAULT_XP_TO_NEXT);
        xpToNext.resolve(ctx, "XpToNext");
        ctx.push("Experience");
        for (int i = 0; i < experience.length; i++)
            experience[i].link(ctx, i);

        ctx.pop();
        ctx.push("OnLevelUp");
        for (int i = 0; i < onLevelUp.length; i++)
            onLevelUp[i].link(ctx, i);

        ctx.pop();
        ctx.pop();
    }

    public ScaledFloat xpToNext() {
        return xpToNext;
    }

    /** The compiled XP sources (empty when the ability declares none). */
    public AbilityProgram.XpSource[] compileExperience()
    {
        if (experience.length == 0) return AbilityProgram.XpSource.NONE;
        AbilityProgram.XpSource[] sources = new AbilityProgram.XpSource[experience.length];
        for (int i = 0; i < experience.length; i++)
            sources[i] = experience[i].compile();
        return sources;
    }

    /** Compiles every level-up hook's action block into {@code builder} (before the program is built). */
    public void compileLevelUp(ProgramBuilder builder)
    {
        for (LevelHookDef hook : onLevelUp)
            hook.compile(builder);
    }

    /** The compiled level-up hooks (empty when the ability declares none). */
    public AbilityProgram.LevelHook[] compileHooks()
    {
        if (onLevelUp.length == 0) return AbilityProgram.LevelHook.NONE;
        AbilityProgram.LevelHook[] hooks = new AbilityProgram.LevelHook[onLevelUp.length];
        for (int i = 0; i < onLevelUp.length; i++)
            hooks[i] = onLevelUp[i].compiled();
        return hooks;
    }

    public LevelingDef withXpToNext(ScaledFloat value)
    {
        this.xpToNext = value;
        return this;
    }

    /** Code-authoring: appends one XP source (same array the JSON "Experience" fills). */
    public LevelingDef withExperience(XpSourceDef source)
    {
        XpSourceDef[] grown = new XpSourceDef[experience.length + 1];
        System.arraycopy(experience, 0, grown, 0, experience.length);
        grown[experience.length] = source;
        this.experience = grown;
        return this;
    }

    /** Code-authoring: appends one level-up hook (same array the JSON "OnLevelUp" fills). */
    public LevelingDef withOnLevelUp(LevelHookDef hook)
    {
        LevelHookDef[] grown = new LevelHookDef[onLevelUp.length + 1];
        System.arraycopy(onLevelUp, 0, grown, 0, onLevelUp.length);
        grown[onLevelUp.length] = hook;
        this.onLevelUp = grown;
        return this;
    }
}
