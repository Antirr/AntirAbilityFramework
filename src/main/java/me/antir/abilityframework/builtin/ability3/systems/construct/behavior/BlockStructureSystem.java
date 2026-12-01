package me.antir.abilityframework.builtin.ability3.systems.construct.behavior;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.BlockStructure;

import javax.annotation.Nonnull;

/**
 * Restores a BlockStructure's recorded blocks when its construct is removed (expiry,
 * desummon, kill — any REMOVE). UNLOAD restores too: constructs are session-scoped in
 * this phase, so an unloaded dome would otherwise leak its blocks permanently.
 */
public class BlockStructureSystem extends RefSystem<EntityStore>
{
    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(Construct.getComponentType(), BlockStructure.getComponentType());
    }

    @Override
    public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason,
                              @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
    }

    @Override
    public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason,
                               @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        BlockStructure structure = store.getComponent(ref, BlockStructure.getComponentType());
        if (structure != null) structure.restore(store.getExternalData().getWorld());
    }
}
