package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.HolderSystem;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityModsComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityUnlocksComponent;

import javax.annotation.Nonnull;

/**
 * Gives every player and NPC the components a caster is made of, before the entity enters the store.
 *
 * <p>So nothing ever has to attach them at runtime. A runtime attach goes through a command buffer,
 * whose reads see only the committed store: two writers in one tick (a join-hook kit and a trait
 * grant, two casts spending one charge) both see nothing and both queue an add, and the second flush
 * kills the world thread. Attached on the holder, the component is already committed by the first
 * tick anyone can reach the entity, and a plain {@code getComponent} is always enough.
 *
 * <p>Runs on {@link AddReason#LOAD} too. A save already carries the components, so that is a no-op
 * there, except for a save written before this system existed.
 *
 * <ul>
 * <li>Unlocks are player-only: they gate what a player may learn from a skill tree, and an NPC's kit
 *     is authored whole.</li>
 * <li>Other components (cooldowns, markers, blocking, overrides) land on arbitrary targets, constructs
 *     included, so they stay attach-on-first-write through {@code PendingAttach}.</li>
 * </ul>
 */
public final class CasterSetupSystem extends HolderSystem<EntityStore>
{
    @Override
    public Query<EntityStore> getQuery() {
        return Query.or(PlayerRef.getComponentType(), NPCComponent.getComponentType());
    }

    @Override
    public void onEntityAdd(@Nonnull Holder<EntityStore> holder, @Nonnull AddReason reason, @Nonnull Store<EntityStore> store)
    {
        holder.ensureComponent(AbilityStorageComponent.getComponentType());
        holder.ensureComponent(AbilityLoadoutComponent.getComponentType());
        holder.ensureComponent(AbilityModsComponent.getComponentType());
        holder.ensureComponent(AbilityDataComponent.getComponentType());

        if (holder.getComponent(PlayerRef.getComponentType()) != null)
            holder.ensureComponent(AbilityUnlocksComponent.getComponentType());
    }

    @Override
    public void onEntityRemoved(@Nonnull Holder<EntityStore> holder, @Nonnull RemoveReason reason, @Nonnull Store<EntityStore> store)
    {
    }
}
