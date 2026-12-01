package me.antir.abilityframework.builtin.ability3.systems.core;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.ResolvedSlots;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotSync;
import me.antir.abilityframework.builtin.ability3.core.dispatch.Variants;
import me.antir.abilityframework.builtin.ability3.debug.CastTrace;

import javax.annotation.Nonnull;

/**
 * The slot-state watcher + sync pump (moves-runners-dispatch design 8): archetype-scoped
 * to {@link ResolvedSlots} (entities that never chained a combo or swapped a slot cost
 * nothing). Mirrors the state-variant bits edge-triggered — a crouch that changes what
 * Primary MEANS bumps the generation — then pushes one batched notification per dirty
 * entity per tick through the {@link SlotSync} listener seam.
 */
public class SlotSyncSystem extends EntityTickingSystem<EntityStore>
{
    @Override
    public Query<EntityStore> getQuery() {
        return ResolvedSlots.getComponentType();
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        ResolvedSlots slots = archetypeChunk.getComponent(entityIdx, ResolvedSlots.getComponentType());
        if (slots == null) return;
        Ref<EntityStore> entity = archetypeChunk.getReferenceTo(entityIdx);
        int before = slots.variantBits();
        int bits = Variants.compute(store, entity);
        slots.setVariantBits(bits);
        if (bits != before && CastTrace.active()) CastTrace.log(commandBuffer, entity, "variants: " + Variants.describe(bits));
        if (!SlotSync.hasListeners() || !slots.claimSync()) return;
        SlotSync.notifyChanged(store, commandBuffer, entity, slots);
    }
}
