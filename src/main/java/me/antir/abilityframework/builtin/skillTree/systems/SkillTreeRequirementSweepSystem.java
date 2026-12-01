package me.antir.abilityframework.builtin.skillTree.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.api.events.AttributeChangedEvent;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Re-runs {@link SkillTreeService#sweep} when an attribute changes — the common way a node's
 * {@code Requirements} ("Speed at least 10") go from unmet to met.
 *
 * <p>Event-driven rather than ticked on purpose: a requirement's inputs only move when something
 * moves them, so polling every tick would burn work to observe nothing almost every time. The
 * other two edges are covered where they happen — an ability level-up in
 * {@link AbilityLevelUpSkillTreeListener}, and a node purchase in {@link SkillNodeUnlockedHandler}
 * (buying one node can satisfy the next node's parent gate or an AbilityUnlocked requirement).
 */
public class SkillTreeRequirementSweepSystem extends EntityEventSystem<EntityStore, AttributeChangedEvent>
{
    public SkillTreeRequirementSweepSystem()
    {
        super(AttributeChangedEvent.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return SkillTreeComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AttributeChangedEvent event)
    {
        // A cancelled change never lands, so acting on it would announce a node the player did not
        // actually qualify for.
        if (event.isCancelled()) return;

        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        // Filtered: a change to an attribute no tree gates on costs a set lookup, not a full walk.
        SkillTreeService.sweepForAttribute(store, commandBuffer, ref, event.typeIndex);
    }
}
