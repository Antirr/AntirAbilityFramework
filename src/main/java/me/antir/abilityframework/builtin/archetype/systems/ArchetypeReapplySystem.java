package me.antir.abilityframework.builtin.archetype.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeService;
import me.antir.abilityframework.builtin.archetype.component.ArchetypeComponent;
import me.antir.abilityframework.builtin.archetype.api.events.ArchetypeEvents;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Applies every {@link ArchetypeEvents.Reapply} — the "recompute this slot's effects in place"
 * counterpart to {@link ArchetypeSlotSystem}.
 *
 * <p>Exists purely to hand callers a {@code CommandBuffer}: {@code onGranted}/{@code onRevoked} need
 * one, and the places that most need a re-apply (a player-join hook, a UI callback, a command) are
 * outside any system and cannot obtain one. Dispatching an event and doing the work here is the same
 * route {@link ArchetypeService#changeSlot} already takes for swaps.
 */
public class ArchetypeReapplySystem extends EntityEventSystem<EntityStore, ArchetypeEvents.Reapply>
{
    public ArchetypeReapplySystem() {
        super(ArchetypeEvents.Reapply.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return ArchetypeComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> cmd, @Nonnull ArchetypeEvents.Reapply event)
    {
        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        ArchetypeService.reapplySlot(event.slot, ref, store, cmd);
    }
}
