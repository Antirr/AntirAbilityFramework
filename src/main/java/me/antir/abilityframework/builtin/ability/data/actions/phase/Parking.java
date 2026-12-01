package me.antir.abilityframework.builtin.ability.data.actions.phase;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;

/**
 * An action that may park: {@link #execute} ends with {@link AbilityContext#park()}, leaving the
 * program counter on this instruction, and {@link #advance} resolves it on a later tick. What follows
 * a phase is {@code pc + 1}; phases know nothing about each other.
 */
public interface Parking extends IAction
{
    /**
     * One tick while parked. Entered with the flow at {@link AbilityContext#PARK} and the pc on the
     * next instruction. Do nothing to stay parked, or call {@link AbilityContext#run()},
     * {@link AbilityContext#jump(int)} or {@link AbilityContext#stop(int)}.
     */
    void advance(AbilityContext ctx);

    /**
     * Whether release governs how this phase ends (charge segments, channels), which entitles it to
     * spend {@code AbilityCast#holdCredit}. A timed charge step reads the hold but does not
     * {@link #wantsHold()}.
     */
    default boolean readsHold() {
        return false;
    }

    /**
     * Whether this phase can only resolve by letting go (a channel, an untimed charge segment). A move
     * made only of these has nothing to say to a tap; {@code Program#wantsHold} derives from it.
     */
    default boolean wantsHold() {
        return false;
    }
}
