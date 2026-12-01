package me.antir.abilityframework.builtin.archetype.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeService;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeSignals;
import me.antir.abilityframework.builtin.archetype.component.ArchetypeComponent;
import me.antir.abilityframework.builtin.archetype.data.IArchetype;
import me.antir.abilityframework.builtin.archetype.api.events.ArchetypeEvents;
import me.antir.abilityframework.builtin.archetype.data.ArchetypeSlot;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Applies every {@link ArchetypeEvents.Changed} for every registered {@link ArchetypeSlot}.
 *
 * <p>This is the one handler that used to be copy-pasted once per identity axis. The swap is
 * ordered revoke → write → grant so that the incoming archetype's {@code onGranted} observes the
 * new index already committed: a grade whose bonuses are keyed by faction, for instance, reads the
 * faction the swap just installed rather than the one it replaced. The slot's
 * {@link ArchetypeSlot.ChangeHook} runs last, after the identity is fully applied.
 *
 * <p>Indices whose archetype is missing or of the wrong type for the slot are skipped rather than
 * granted, but the write still happens — clearing a slot to {@code -1} is a legitimate change, and
 * so is pointing it at an identity-only asset with no archetype behind it.
 */
public class ArchetypeSlotSystem extends EntityEventSystem<EntityStore, ArchetypeEvents.Changed>
{
    public ArchetypeSlotSystem() {
        super(ArchetypeEvents.Changed.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return ArchetypeComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> cmd, @Nonnull ArchetypeEvents.Changed event)
    {
        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        ArchetypeSlot slot = event.slot;

        // 1. Revoke the outgoing archetype (no-op when the slot was empty).
        IArchetype old = slot.resolve(event.oldIndex);
        if (old != null) ArchetypeService.revoke(old, ref, store, cmd);

        // 2. Commit the new index before granting — onGranted implementations that cross-reference
        //    other slots must see the identity they are being applied to, not the previous one.
        slot.setIndex(event.newIndex, ref, store, cmd);

        // 3. Grant the incoming archetype.
        IArchetype next = slot.resolve(event.newIndex);
        if (next != null) ArchetypeService.grant(next, ref, store, cmd);

        // 4. Module-specific follow-up that needs both indices at once.
        slot.runAfterChange(event, ref, store, cmd);

        // 5. Wake the gates that watch this AXIS. The grant and revoke above each raised their own
        //    Archetype:<id>, which is everything a gate naming one archetype needs; a gate that
        //    compares ranks ("at least Grade Two") can name none of them and watches the slot
        //    instead. Raised last, after the follow-up hook, for the same reason the grant is
        //    ordered after the index write — a re-tested requirement must read the settled identity.
        ArchetypeSignals.slotChanged(cmd, ref, slot);
    }
}
