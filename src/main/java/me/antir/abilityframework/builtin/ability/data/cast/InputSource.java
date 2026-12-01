package me.antir.abilityframework.builtin.ability.data.cast;

import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.events.CastRequest;
import me.antir.abilityframework.builtin.ability.components.runtime.input.CastQueue;
import me.antir.abilityframework.builtin.ability.data.actions.state.SetState;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

/**
 * Turns queued {@link CastPress}es into {@link CastRequest}s: the deferred input path (radial picks,
 * presses buffered through a windup, NPCs and commands without a command buffer). A cast interaction
 * dispatches directly instead; both paths end at the same request and gates, the queue just costs a
 * tick.
 *
 * <p>Besides translating, it arms a stance the press carried: a mode wheel pick needs a command buffer
 * for the state's transitions, and the gather is the first place one exists.
 */
public final class InputSource implements CastSource
{
    @Override
    public String name() {
        return "Input";
    }

    @Override
    public boolean hasPending(Store<EntityStore> store)
    {
        ResourceType<EntityStore, CastQueue> type = CastQueue.getResourceType();
        return type != null && !store.getResource(type).isEmpty();
    }

    @Override
    public void gather(GatherContext out)
    {
        ResourceType<EntityStore, CastQueue> type = CastQueue.getResourceType();
        if (type == null) return;

        Store<EntityStore> store = out.store();
        long tick = store.getExternalData().getWorld().getTick();
        int tps = store.getExternalData().getWorld().getTps();

        for (CastPress press : store.getResource(type).drain())
        {
            if (press.caster() == null || !press.caster().isValid()) continue;

            // Before the request, so a press that switches and casts casts in the new mode.
            if (press.arms())
                SetState.arm(out.commands(), press.caster(), press.ability(), press.state(), tick, tps);

            // A pure stance pick is done; raising it would run the stance's Execute, i.e. the toggle.
            if (!press.casts()) continue;

            CastRequest request = out.request(press.caster())
                .setSlot(press.slot())
                .setInput(press.input())
                .setInputHeld(press.held())
                // Derived from motion: a queued press has no client sync data (NPCs, radial picks).
                // A player's button press sets the client value in CastAbilityInteraction instead.
                .setDirection(MoveStates.derive(store, press.caster()));

            // A fixed press (ability-bound item) bypasses loadout and learned gate; costs and
            // cooldowns still apply.
            if (press.isFixed()) request.setAbility(press.ability()).setFixed(true);
            else request.setBar(press.bar());

            // Resolved here by name because a queued index can go stale across an asset reload.
            // Unknown names fall through to the bind table.
            if (press.namesMove())
            {
                // The presser's own copy, so a move added by a mod resolves too.
                ProgramRegistry.Compiled compiled = AbilityPrograms.of(store, press.caster(), press.ability());
                int move = compiled != null ? compiled.indexOf(press.move()) : -1;
                if (move >= 0) request.setMoveIndex(move);
            }

            out.raise(request);
        }
    }
}
