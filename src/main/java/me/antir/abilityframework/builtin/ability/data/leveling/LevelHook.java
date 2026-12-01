package me.antir.abilityframework.builtin.ability.data.leveling;

import me.antir.abilityframework.builtin.ability.data.actions.ActionList;

/**
 * One entry of {@code "Leveling": { "OnLevelUp": [ ... ] }} (or {@code OnLevelDown}, run per level
 * lost), run with the learner as caster.
 *
 * <pre>
 * "OnLevelUp": [
 *   { "Do": [ { "Notify": { "Text": "Your technique deepens." } } ] },
 *   { "At": 5, "Do": [ { "Modifier": { "Source": "Mastery", "Match": "#Domain_Field/*", "Mult": 1.2 } } ] }
 * ]
 * </pre>
 *
 * <ul>
 * <li>{@code "At"}: the level this entry runs at, compared against each level crossed; absent means
 *     every level.</li>
 * <li>{@code "Do"}: compiled as an {@link ActionList}, so it cannot wait (nothing resumes it).</li>
 * </ul>
 */
public final class LevelHook
{
    public static final LevelHook[] EMPTY_ARRAY = new LevelHook[0];

    public static final int EVERY_LEVEL = 0;

    private final int at;
    private final ActionList actions;

    public LevelHook(int at, ActionList actions)
    {
        this.at = Math.max(EVERY_LEVEL, at);
        this.actions = actions != null ? actions : ActionList.EMPTY;
    }

    public int at() {
        return this.at;
    }

    public ActionList actions() {
        return this.actions;
    }

    public boolean matches(int level) {
        return this.at == EVERY_LEVEL || this.at == level;
    }

    public boolean isEmpty() {
        return this.actions.isEmpty();
    }
}
