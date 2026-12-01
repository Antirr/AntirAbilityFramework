package me.antir.abilityframework.builtin.ability7.compile;

import me.antir.abilityframework.builtin.ability7.core.progression.Requirement;

import javax.annotation.Nullable;

/**
 * An ability's {@code Unlock} block: how it is learned through play rather than handed out.
 *
 * <pre>
 * "Unlock": {
 *   "Requires": [ { "Level": { "Ability": "A7_Pull_Orb", "AtLeast": 5 } }, { "Witnessed": "A7_Domain_Field" } ],
 *   "Message": "You understand what you saw inside that domain."
 * }
 * "Unlock": { "Trigger": "NearDeath", "Chance": 0.05, "Message": "..." }
 * </pre>
 *
 * Without a {@code Trigger} the ability is learned as soon as every requirement holds (checked when a
 * level, a learn or a sighting could have changed that, and on a slow sweep). With one, it is checked
 * only when that trigger is raised, and then {@code Chance} is rolled. Anything that simply learns the
 * ability ({@code Learn}, {@code /a7 learn}, a skill node) skips all of it.
 */
public final class CompiledUnlock
{
    public final Requirement[] requires;
    /** The trigger that checks this gate, or null to check it whenever its inputs may have changed. */
    @Nullable
    public final String trigger;
    /** Rolled when a trigger finds every requirement met. */
    public final float chance;
    /** Level it is learned at. */
    public final int level;
    /** Put it in the first free loadout slot as well. */
    public final boolean equip;
    /** Shown with the learn notice ({@code server.} keys are translated). */
    @Nullable
    public final String message;

    CompiledUnlock(Requirement[] requires, @Nullable String trigger, float chance, int level, boolean equip, @Nullable String message)
    {
        this.requires = requires;
        this.trigger = trigger;
        this.chance = chance;
        this.level = level;
        this.equip = equip;
        this.message = message;
    }
}
