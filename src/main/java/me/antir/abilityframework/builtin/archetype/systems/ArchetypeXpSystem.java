package me.antir.abilityframework.builtin.archetype.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeService;
import me.antir.abilityframework.builtin.archetype.component.ArchetypeComponent;
import me.antir.abilityframework.builtin.archetype.data.IArchetype;
import me.antir.abilityframework.builtin.archetype.api.events.ArchetypeEvents;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Applies every {@link ArchetypeEvents.XpRequest}.
 *
 * <p>Exists purely to hand callers a {@code CommandBuffer}: crossing a level boundary runs
 * {@link IArchetype#onMasteryLevelUp}, which needs one, and the places that award mastery XP outside
 * a system (a command, a quest completion, a UI grant) cannot obtain one.
 */
public class ArchetypeXpSystem extends EntityEventSystem<EntityStore, ArchetypeEvents.XpRequest>
{
    public ArchetypeXpSystem() {
        super(ArchetypeEvents.XpRequest.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return ArchetypeComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> cmd, @Nonnull ArchetypeEvents.XpRequest event)
    {
        IArchetype archetype = event.archetype();
        if (archetype == null) return;

        ArchetypeService.addXp(archetype, event.amount, chunk.getReferenceTo(index), store, cmd);
    }
}
