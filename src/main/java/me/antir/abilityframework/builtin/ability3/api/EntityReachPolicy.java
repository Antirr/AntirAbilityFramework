package me.antir.abilityframework.builtin.ability3.api;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * The extension point for vetoing which ENTITIES an ability may act on — the counterpart to
 * {@link BlockProtectionPolicy}, which does the same for block edits. Installed through
 * {@link AbilityApi#addEntityReachPolicy}.
 *
 * <p>Consulted wherever an action gathers or applies to a target: every {@code TargetQuery} (through
 * the context's target buffer, so {@code ForEachTarget} and everything downstream of it — DealDamage,
 * ApplyEffect — are covered by one gate) and the actions that scan the world directly rather than
 * filling that buffer (Pull, ApplyImpulse, PinEntities).
 *
 * <p><b>Contract.</b> Called once per candidate entity, not once per block, so it is a far cooler
 * path than block protection — a scan touches a handful of entities where a domain writes thousands
 * of blocks. Store access is acceptable here. Implementations must still be pure: return a verdict,
 * do not mutate.
 *
 * <p>Policies are chained: an entity is reachable only if EVERY installed policy allows it. There is
 * no force-allow — deny always wins.
 */
@FunctionalInterface
public interface EntityReachPolicy
{
    /**
     * @param caster the entity whose ability is acting, or null when unknown
     * @param actor  the entity the effect emanates from — the construct running the action, which
     *               for a projectile or an orb is somewhere else entirely from its caster
     * @param target the candidate entity
     * @return true to permit the effect to reach this target
     */
    boolean allows(World world, @Nullable Ref<EntityStore> caster, @Nullable Ref<EntityStore> actor,
                   Ref<EntityStore> target);
}
