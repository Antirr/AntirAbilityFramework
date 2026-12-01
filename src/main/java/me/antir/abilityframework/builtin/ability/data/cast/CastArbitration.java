package me.antir.abilityframework.builtin.ability.data.cast;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.program.Program;

import javax.annotation.Nullable;

/**
 * Reads {@link CastRules} against every cast parked in the caster's {@link CastLanes} and returns
 * one verdict.
 *
 * <ul>
 * <li>Decides everything, commits nothing: lanes can disagree (one invites the cut, another refuses),
 *     so one refusal anywhere discards all interrupts and the press is denied untouched. Same
 *     two-phase shape as the engine's {@code InteractionManager.applyRules}.</li>
 * <li>Asked twice per press: {@code CastGateSystems.RulesGate} reads only {@link Verdict#blockedBy()}
 *     (safe for probes), {@code AbilitySystems.activate} reads only {@link Verdict#lanes()} after all
 *     gates pass, so an interrupt happens only for a press that really casts.</li>
 * </ul>
 */
public final class CastArbitration
{
    public static final Verdict CLEAR = new Verdict(null, 0);

    private CastArbitration() {}

    /** @return {@link #CLEAR} (no allocation) when no rule applies */
    public static Verdict evaluate(@Nullable ComponentAccessor<EntityStore> access,
                                   @Nullable Ref<EntityStore> caster, @Nullable Program starting)
    {
        if (access == null || caster == null || !caster.isValid() || starting == null) return CLEAR;

        CastRules rules = starting.rules();
        int lanes = 0;
        Program blockedBy = null;

        for (int lane = 0; lane < CastLanes.COUNT; lane++)
        {
            AbilityCast parked = access.getComponent(caster, CastLanes.castType(lane));
            if (parked == null) continue;

            Program running = parked.program;
            if (running == null) continue;

            // Same ability is the ordinary displace; your own Blocking must not refuse a re-press.
            if (running.abilityId() == starting.abilityId()) continue;

            CastRules runningRules = running.rules();
            // Fast reject: unruled kits pay nothing.
            if (rules.isEmpty() && !runningRules.answersStarts()) continue;

            // A stale clock id means that cast already ended this tick (same check as AbilitySystems.interrupt).
            if (parked.duration.castId != parked.castId) continue;

            // Interrupt before refusal: a cast about to be cut cannot refuse what cuts it.
            if (rules.interrupts(starting.abilityId(), starting.tags(),
                runningRules, running.abilityId(), running.tags()))
            {
                lanes |= 1 << lane;
                continue;
            }

            if (blockedBy == null && rules.refusedBy(starting.abilityId(), starting.tags(),
                runningRules, running.abilityId(), running.tags()))
            {
                blockedBy = running;
            }
        }

        if (blockedBy != null) return new Verdict(blockedBy, 0);
        return lanes == 0 ? CLEAR : new Verdict(null, lanes);
    }

    /**
     * {@code blockedBy} and {@code lanes} are never both set.
     *
     * @param lanes bitmask of {@link CastLanes} ids whose parked cast this press ends
     */
    public record Verdict(@Nullable Program blockedBy, int lanes)
    {
        public boolean blocked() {
            return this.blockedBy != null;
        }

        public boolean cuts(int lane) {
            return (this.lanes & (1 << lane)) != 0;
        }

        public boolean cutsAnything() {
            return this.lanes != 0;
        }
    }
}
