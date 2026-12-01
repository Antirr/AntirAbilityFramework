package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.entity.damage.DamageDataComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.combat.NativeGuard;
import me.antir.abilityframework.builtin.ability.api.combat.NativeGuardPolicy;
import me.antir.abilityframework.builtin.ability.components.runtime.scratch.NativeGuardState;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Guard;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Parry;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * The native half of the {@code Guard} verb: the engine's own weapon block, turned into a real
 * {@link Guard} stance so stock weapons join the same combat system as authored guards.
 *
 * <ul>
 * <li>Raises a mark only; all damage handling stays in {@code CombatMarkerSystems.Defend}, so host
 *     {@code GuardModifier}s apply to a stock sword too.</li>
 * <li>Polls {@code DamageDataComponent.getCurrentWielding()} (interactions are state, not events) and
 *     derives edges through {@link NativeGuardState}; that field is the engine's own authority.</li>
 * <li>A live ability {@code Guard} always wins: never overwritten, never stripped by a native block
 *     coming down.</li>
 * <li>The parry window is rate-limited by the policy's cooldown
 *     ({@link NativeGuardState#lastParryTick}); the engine gives a rising edge on every press.</li>
 * <li>Inert unless a host installs a {@link NativeGuardPolicy} ({@link NativeGuard}).</li>
 * </ul>
 */
public final class NativeGuardSystem extends EntityTickingSystem<EntityStore>
{
    private Query<EntityStore> query;

    public static void register(@Nonnull ComponentRegistryProxy<EntityStore> entityRegistry) {
        entityRegistry.registerSystem(new NativeGuardSystem());
    }

    /** Scoped to {@code DamageDataComponent}, which carries {@code getCurrentWielding}. */
    @Nullable
    @Override
    public Query<EntityStore> getQuery()
    {
        if (query == null) query = DamageDataComponent.getComponentType();
        return query;
    }

    @Override
    public void tick(float deltaTime, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        NativeGuardPolicy policy = NativeGuard.policy();
        if (policy == null) return;

        DamageDataComponent damageData = chunk.getComponent(index, DamageDataComponent.getComponentType());
        boolean guarding = damageData != null && damageData.getCurrentWielding() != null;

        // Not blocking and nothing remembered: the common case, and it writes nothing.
        NativeGuardState state = chunk.getComponent(index, NativeGuardState.getComponentType());
        if (state == null && !guarding) return;

        Ref<EntityStore> self = chunk.getReferenceTo(index);
        if (self == null || !self.isValid()) return;

        long tick = store.getExternalData().getWorld().getTick();
        if (state == null)
        {
            state = PendingAttach.attach(commandBuffer, self, NativeGuardState.getComponentType(),
                NativeGuardState::new, tick);
        }

        if (guarding && !state.wasGuarding) raise(store, commandBuffer, self, state, policy, tick);
        else if (!guarding && state.wasGuarding) drop(commandBuffer, self, state);
        state.wasGuarding = guarding;
    }

    /** Puts the stance up, unless an authored one is already there. */
    private static void raise(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                              NativeGuardState state, NativeGuardPolicy policy, long tick)
    {
        if (commandBuffer.getComponent(self, Guard.getComponentType()) != null) return;

        NativeGuardPolicy.Stance stance = policy.stance(store, commandBuffer, self);
        if (stance == null) return;

        commandBuffer.putComponent(self, Guard.getComponentType(),
            Guard.raised(stance.mode(), stance.amount(), stance.angle(), stance.staminaPerHit(), stance.stat()));
        state.ownsGuard = true;

        openParry(store, commandBuffer, self, state, stance, tick);
    }

    /**
     * Opens the parry read in front of the block, when the policy asks for one and the cooldown allows.
     * Put rather than PendingAttach, as the {@code Guard} verb does: re-raising refreshes.
     */
    private static void openParry(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                  NativeGuardState state, NativeGuardPolicy.Stance stance, long tick)
    {
        if (stance.parrySeconds() <= 0.0f) return;

        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        long cooldownTicks = Math.round(stance.parryCooldownSeconds() * tps);
        if (state.lastParryTick != Long.MIN_VALUE && tick - state.lastParryTick < cooldownTicks) return;

        // Numbers before the put: onAttached turns Seconds into an absolute expiry. The full form, so a
        // deflected stock sword leaves the same opening and counter as a technique. InterruptSelf is
        // false: no cast holds a native block up.
        commandBuffer.putComponent(self, Parry.getComponentType(),
            Parry.opened(stance.parrySeconds(), stance.parryAngle(),
                stance.parryExposes(), stance.parryExposeSeconds(),
                "", stance.parryRiposte(), stance.parryRiposteSeconds(), stance.parryGrace(),
                false, true));
        state.lastParryTick = tick;
    }

    /** Takes the stance down, and only if it was ours. */
    private static void drop(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self, NativeGuardState state)
    {
        if (!state.ownsGuard) return;
        state.ownsGuard = false;
        // tryRemove: the guard may already be gone, broken by a hit the stamina could not pay for.
        commandBuffer.tryRemoveComponent(self, Guard.getComponentType());
    }
}
