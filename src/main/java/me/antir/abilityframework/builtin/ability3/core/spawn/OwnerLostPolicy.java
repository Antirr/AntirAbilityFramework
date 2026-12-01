package me.antir.abilityframework.builtin.ability3.core.spawn;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * What a construct does when its owner dies, logs out, or is removed (design doc 8.9).
 * The construct's tag stores the policy NAME; {@code SummonPolicySystems} resolves it
 * through {@link SpawnStrategies#OWNER_LOST_POLICIES} when the owner is lost, so content
 * can add policies like "turn wild" without touching core.
 */
public interface OwnerLostPolicy
{
    void onOwnerLost(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> summon);
}
