package me.antir.abilityframework.builtin.skillTree.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;
import me.antir.abilityframework.builtin.skillTree.data.effect.ISkillNodeEffect;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;
import me.antir.abilityframework.builtin.skillTree.api.events.SkillNodeUnlockedEvent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Applies a purchased node's effects, tells the player, and re-sweeps for what that opened up. */
public class SkillNodeUnlockedHandler extends EntityEventSystem<EntityStore, SkillNodeUnlockedEvent>
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public SkillNodeUnlockedHandler()
    {
        super(SkillNodeUnlockedEvent.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        // The tree record: a node cannot have been unlocked on an entity that has no progress, and
        // the effects below reach whatever they grant through their own APIs.
        return SkillTreeComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull SkillNodeUnlockedEvent event)
    {
        ISkillNode node = event.getNode();
        LOGGER.atInfo().log("[SkillTree]: Player unlocked node '%s' (index %d) in tree '%s'", node.getDisplayName(), node.getNodeIndex(), event.treeId);

        Ref<EntityStore> ref = chunk.getReferenceTo(index);

        // Apply the effects of the RANK just bought. Ranks stack: rank 2's effects land on top of
        // rank 1's, which is the only honest model while effects are only removable per whole tree.
        // Each effect is isolated: this handler runs synchronously inside the purchase, which the UI
        // called, so an effect that throws used to escape all the way out and leave the page stuck
        // loading forever — with the node already recorded as bought. One bad effect now costs its
        // own grant and nothing else.
        for (ISkillNodeEffect effect : node.effectsFor(event.level))
        {
            if (effect == null) continue;
            try
            {
                effect.apply(ref, store, commandBuffer, node, event.level);
            }
            catch (RuntimeException e)
            {
                LOGGER.atSevere().withCause(e).log("[SkillTree] node '%s' rank %d: effect %s failed to apply",
                        node.getDisplayName(), event.level, effect.getClass().getSimpleName());
            }
        }

        PlayerRef player = commandBuffer.getComponent(ref, PlayerRef.getComponentType());
        if (player != null)
        {
            String label = node.isLevelable() ? node.getDisplayName() + " " + event.level : node.getDisplayName();
            player.sendMessage(Message.raw("Learned: " + label));
        }

        // Unlocking this node can open the next one: it satisfies that node's parent gate, and its
        // effects may satisfy an AbilityUnlocked/Data requirement further along.
        SkillTreeService.sweep(store, commandBuffer, ref);
    }
}
