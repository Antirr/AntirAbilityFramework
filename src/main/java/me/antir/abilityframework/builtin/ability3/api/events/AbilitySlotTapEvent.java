package me.antir.abilityframework.builtin.ability3.api.events;

import com.hypixel.hytale.component.system.EcsEvent;

/**
 * "Tap this loadout slot's button" — a slot press submitted by something that is not the button.
 *
 * <p>The ability wheel needs it for two reasons. A menu has no {@code CommandBuffer}, and dispatching
 * an entity event is how it borrows one; and a slot tap is not a cast, so there was nothing on the
 * cast funnel that could express it. Tapping a slot means whatever that ability has decided it
 * means — fire its entry move, charge it, or select the ability so its Primary/Secondary come alive
 * — and only {@code SlotActivateInteraction} knows which.
 *
 * <p>Which is the point: a wheel tile that fires {@code AbilityCastRequestEvent} instead casts the
 * ability's MAIN TIMELINE, and a move-only ability such as Reinforcement or Pull Orb has no main
 * timeline to run, so the tile did nothing at all while its slot key worked fine.
 */
public class AbilitySlotTapEvent extends EcsEvent
{
    /** Slot index within the caster's ACTIVE bar — not a book slot. */
    private final int loadoutSlot;

    public AbilitySlotTapEvent(int loadoutSlot)
    {
        this.loadoutSlot = loadoutSlot;
    }

    public int loadoutSlot() {
        return loadoutSlot;
    }
}
