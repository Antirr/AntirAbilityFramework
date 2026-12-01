package me.antir.abilityframework.builtin.ability3.core.slots;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.core.dispatch.LoadoutSync;

import javax.annotation.Nonnull;

/**
 * The loadout-change watcher: the single drainer of {@link AbilityLoadout}'s dirty flag. On the
 * overwhelmingly common tick it reads one boolean per entity (plus one per bar) and returns; when the
 * flag is set it diffs the {@link LoadoutWatchState} snapshot, re-takes it, and publishes one
 * {@link LoadoutSync.Change} carrying the old&rarr;new detail.
 *
 * <p>Being the sole drainer is what lets the detector be a flag rather than a per-consumer generation
 * counter — the fan-out to however many HUDs, menus and content listeners exist happens through
 * {@link LoadoutSync}, after the clear, not by racing for it.
 *
 * <p>Scoped to players ({@link PlayerRef}), like {@link SlotHeldSystem}'s query. Everything this seam
 * feeds is a UI surface — HUDs, menus, bar widgets — and nothing NPC-shaped needs it: the NPC ability
 * path casts by id through {@code NpcAbilityIntent} and never reads a loadout bar. That keeps the
 * snapshot component off every NPC in the world, so no listener gate is needed and
 * {@link LoadoutWatchState#revision()} is always live for menus that poll rather than register.
 *
 * <p>An NPC that does hold a loadout simply keeps its dirty flag set forever, which costs nothing —
 * this system is the only thing that reads it.
 */
public final class LoadoutSyncSystem extends EntityTickingSystem<EntityStore>
{
    @Nonnull
    private static final Query<EntityStore> QUERY =
        Query.and(AbilityLoadout.getComponentType(), PlayerRef.getComponentType());

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return QUERY;
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        AbilityLoadout loadout = chunk.getComponent(entityIdx, AbilityLoadout.getComponentType());
        if (loadout == null || !loadout.isDirty()) return;

        Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);
        LoadoutWatchState state = store.getComponent(ref, LoadoutWatchState.getComponentType());
        if (state == null)
        {
            // First sight — attach and pick the work up next tick, once the buffer flushes. The dirty
            // flag stays set, so nothing is lost by deferring a tick.
            commandBuffer.addComponent(ref, LoadoutWatchState.getComponentType(), new LoadoutWatchState());
            return;
        }

        LoadoutSync.Change change = state.sync(loadout);
        loadout.clearDirty();
        if (change != null)
            LoadoutSync.notifyChanged(store, commandBuffer, ref, loadout, change);
    }
}
