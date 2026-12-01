package me.antir.abilityframework.builtin.ability3.core.spawn;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructDespawn;

/**
 * The BUILT-IN owner-lost policies, as an enum so core code names them by constant instead of by
 * string literal — the authored name lives on the constant ({@link #policyName()}) and
 * {@link SpawnStrategies#bootstrap()} registers straight off {@link #values()}, so a name can never
 * drift between the registration and the callers that default to it.
 *
 * <p>The {@link SpawnStrategies#OWNER_LOST_POLICIES} registry stays open on purpose: content
 * plugins add their own {@link OwnerLostPolicy} implementations ("turn wild") without touching this
 * enum, which is why the tag and the authored JSON still carry a NAME rather than an enum value.
 *
 * <p>{@link #DESUMMON} routes through {@link ConstructDespawn} rather than removing the entity
 * outright, so a construct whose system owns a teardown (a barrier's collapse) ends the way that
 * system understands, and honours {@link Construct#ownerLostDelaySeconds} as a grace period.
 */
public enum OwnerLostPolicies implements OwnerLostPolicy
{
    /** Outlive the owner: the construct keeps its OWN lifetime and stops caring that its caster is gone. */
    CONTINUE("Continue")
    {
        @Override
        public void onOwnerLost(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> summon) {}
    },
    /** Leave with the owner, after the construct's authored grace period if it has one. */
    DESUMMON("Desummon")
    {
        @Override
        public void onOwnerLost(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> summon)
        {
            Construct tag = commandBuffer.getComponent(summon, Construct.getComponentType());
            ConstructDespawn.despawn(store, commandBuffer, summon, tag != null ? tag.ownerLostDelaySeconds : 0.0f);
        }
    };

    private final String policyName;

    OwnerLostPolicies(String policyName) {
        this.policyName = policyName;
    }

    /** The name this policy is registered and authored under ({@code "OnOwnerDeath": "Desummon"}). */
    public String policyName() {
        return policyName;
    }
}
