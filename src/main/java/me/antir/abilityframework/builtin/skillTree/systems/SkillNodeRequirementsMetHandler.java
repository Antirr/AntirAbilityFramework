package me.antir.abilityframework.builtin.skillTree.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;
import me.antir.abilityframework.builtin.skillTree.api.events.SkillNodeRequirementsMetEvent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Tells the player when a skill node they could not previously buy has become available. Fires
 * once per node (the sweep records the announcement), so this stays quiet on subsequent stat
 * changes.
 */
public class SkillNodeRequirementsMetHandler extends EntityEventSystem<EntityStore, SkillNodeRequirementsMetEvent>
{
    public SkillNodeRequirementsMetHandler()
    {
        super(SkillNodeRequirementsMetEvent.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return SkillTreeComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull SkillNodeRequirementsMetEvent event)
    {
        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        PlayerRef player = commandBuffer.getComponent(ref, PlayerRef.getComponentType());
        if (player == null) return;

        SkillTreeComponent progress = commandBuffer.getComponent(ref, SkillTreeComponent.getComponentType());
        int points = progress != null ? progress.getSkillPoints(event.treeId) : 0;

        // Say whether they can act on it now, so the message is not a tease when they are short.
        String suffix = points >= event.cost
            ? " (" + event.cost + " point" + (event.cost == 1 ? "" : "s") + " — you can buy it now)"
            : " (needs " + event.cost + " point" + (event.cost == 1 ? "" : "s") + ", you have " + points + ")";

        player.sendMessage(Message.raw("Skill node available: " + event.getNodeName() + suffix));
    }
}
