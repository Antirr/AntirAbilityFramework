package me.antir.abilityframework.builtin.ability3.api.events;

import com.hypixel.hytale.component.system.EcsEvent;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;

/**
 * The cast request funnel (design doc 7): one core, many doors. Players, AI, and
 * scripts all submit this entity event on the caster; validation happens in one place.
 */
public class AbilityCastRequestEvent extends EcsEvent
{
    public enum Origin
    {
        PLAYER,
        AI,
        SCRIPTED,
        /** A world-sourced cast (trigger volumes); routed through the WORLD door. */
        WORLD,
        /**
         * NOT a cast: a state-radial selection that should apply the newly-picked state's
         * {@code Execute} and nothing else — no main timeline, no gate, no cooldown. Exists
         * because a mode wheel has two legitimate meanings: "switch AND activate" (a stance,
         * which wants the ordinary re-fire) and "switch ONLY" (a selector whose main Execute
         * would otherwise fire the thing being selected the moment you pick it).
         */
        STATE_SELECT
    }

    private final String abilityId;
    /**
     * Authored MOVE name to cast instead of the ability's main timeline ("" = timeline).
     * Resolved verbatim against the compiled program's moves; requires the ability to be
     * learned (the move path has no forced door). The NPC/AI door uses this to fire
     * specific moves (e.g. a launch or grid variant) through the same funnel.
     */
    private final String moveName;
    private final Origin origin;
    /** Seconds the input was held before release; 0 for instant/AI casts. */
    private final float chargeSeconds;
    /**
     * Item-bound cast: skip the learned/unlock gate (the ability fires even if the caster
     * hasn't learned it). See {@link AbilityActivator#activate}.
     */
    private final boolean forced;
    /**
     * Input-slot ordinal the press came from (SlotRegistry), or -1 — combo next-hints
     * key off it (slotless doors fall back to Focus inside the hint layer).
     */
    private final int pressOrdinal;

    public AbilityCastRequestEvent(String abilityId, Origin origin)
    {
        this(abilityId, origin, 0.0f);
    }

    public AbilityCastRequestEvent(String abilityId, Origin origin, float chargeSeconds)
    {
        this(abilityId, origin, chargeSeconds, false);
    }

    public AbilityCastRequestEvent(String abilityId, Origin origin, float chargeSeconds, boolean forced)
    {
        this(abilityId, origin, chargeSeconds, forced, -1);
    }

    public AbilityCastRequestEvent(String abilityId, Origin origin, float chargeSeconds, boolean forced, int pressOrdinal)
    {
        this(abilityId, "", origin, chargeSeconds, forced, pressOrdinal);
    }

    public AbilityCastRequestEvent(String abilityId, String moveName, Origin origin, float chargeSeconds, boolean forced, int pressOrdinal)
    {
        this.abilityId = abilityId;
        this.moveName = moveName != null ? moveName : "";
        this.origin = origin;
        this.chargeSeconds = Math.max(0.0f, chargeSeconds);
        this.forced = forced;
        this.pressOrdinal = pressOrdinal;
    }

    public String moveName() {
        return moveName;
    }

    public int pressOrdinal() {
        return pressOrdinal;
    }

    public String abilityId() {
        return abilityId;
    }

    public Origin origin() {
        return origin;
    }

    public float chargeSeconds() {
        return chargeSeconds;
    }

    public boolean forced() {
        return forced;
    }
}
