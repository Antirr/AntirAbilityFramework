package me.antir.abilityframework.builtin.skillTree.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.events.AbilityLevelUp;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Re-runs the skill-tree sweep when an ability levels: that can satisfy an {@code Ability}
 * requirement ("Tools Mastery at 5") on a node nobody could reach a moment ago.
 *
 * <p>Queried on the tree record rather than on an ability book, which is both cheaper and more
 * honest: the question is "does this entity have any tree progress to re-check", and the answer has
 * nothing to do with where the levels are kept.
 */
public class AbilityLevelUpSkillTreeListener extends EntityEventSystem<EntityStore, AbilityLevelUp>
{
    public AbilityLevelUpSkillTreeListener()
    {
        super(AbilityLevelUp.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return SkillTreeComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AbilityLevelUp event)
    {
        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        if (commandBuffer.getComponent(ref, SkillTreeComponent.getComponentType()) == null) return;

        SkillTreeService.sweep(store, commandBuffer, ref);
    }
}
