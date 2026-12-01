package me.antir.abilityframework.builtin.skillTree.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.events.AbilityUnlocked;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Re-runs the skill-tree sweep when an ability is unlocked: that can satisfy an
 * {@code AbilityUnlocked} requirement, and it can make a free node redundant (the player now owns
 * what it grants) or newly reachable.
 *
 * <p>This used to walk the trees itself and auto-unlock cost-0 nodes inline. It no longer does —
 * {@link SkillTreeService#sweep} is the single implementation of "what can be bought now", and a
 * second copy here drifted from it the moment requirements and ranks existed.
 */
public class SkillTreeAbilityChangedHandler extends EntityEventSystem<EntityStore, AbilityUnlocked>
{
    public SkillTreeAbilityChangedHandler()
    {
        super(AbilityUnlocked.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        // The tree record, not the ability book: an entity with no progress has nothing to sweep,
        // and this system has no business knowing which generation holds the abilities.
        return SkillTreeComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AbilityUnlocked event)
    {
        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        if (commandBuffer.getComponent(ref, SkillTreeComponent.getComponentType()) == null) return;

        SkillTreeService.sweep(store, commandBuffer, ref);
    }
}
