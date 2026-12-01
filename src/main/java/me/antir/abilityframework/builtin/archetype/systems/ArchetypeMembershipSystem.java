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
import me.antir.abilityframework.builtin.archetype.data.IArchetype;
import me.antir.abilityframework.builtin.archetype.api.events.ArchetypeEvents;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Applies every {@link ArchetypeEvents.MembershipRequest} — the additive counterpart to
 * {@link ArchetypeSlotSystem}, which can only swap the one
 * occupant a slot holds.
 *
 * <p>Exists purely to hand callers a {@code CommandBuffer}: {@code onGranted}/{@code onRevoked} need
 * one, and the places that add or drop a single archetype (a command, a UI callback, a quest reward)
 * are outside any system and cannot obtain one.
 */
public class ArchetypeMembershipSystem extends EntityEventSystem<EntityStore, ArchetypeEvents.MembershipRequest>
{
    public ArchetypeMembershipSystem() {
        super(ArchetypeEvents.MembershipRequest.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return ArchetypeComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> cmd, @Nonnull ArchetypeEvents.MembershipRequest event)
    {
        IArchetype archetype = event.archetype();
        if (archetype == null) return;

        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        if (event.grant) ArchetypeService.grant(archetype, ref, store, cmd);
        else ArchetypeService.revoke(archetype, ref, store, cmd);
    }
}
