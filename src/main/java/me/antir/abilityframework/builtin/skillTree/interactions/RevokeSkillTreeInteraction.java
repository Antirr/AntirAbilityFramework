package me.antir.abilityframework.builtin.skillTree.interactions;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;

import javax.annotation.Nullable;

/**
 * Takes a skill tree away on use — the renunciation rite, the memory-wipe draught, the respec token
 * that goes further than a respec.
 *
 * <pre>
 * "Interactions": { "Primary": { "Interactions": [
 *   { "Type": "RevokeSkillTree", "Tree": "Sword" } ] } }
 *
 * { "Type": "RevokeSkillTree", "Trees": [ "Sword", "Dagger" ], "Refund": true }
 * </pre>
 *
 * <p>Through {@link SkillTreeService#revokeTree}, never the component's own {@code revokeTree}: the
 * component cannot reach a node's EFFECTS, so dropping the record directly would leave every
 * attribute modifier, granted ability and title the tree handed out still standing on a player who no
 * longer has the tree that explains them.
 *
 * <p>{@code Refund} hands the spent points back. Off by default, because the two readings are
 * genuinely different objects: a respec token gives you your points, and a curse that strips a
 * discipline should not.
 *
 * <p>Fails when the user held none of the named trees, so an authored {@code "Failed"} branch can
 * keep the item.
 */
public class RevokeSkillTreeInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<RevokeSkillTreeInteraction> CODEC = BuilderCodec
        .builder(RevokeSkillTreeInteraction.class, RevokeSkillTreeInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Tree", Codec.STRING),
            (i, v) -> i.tree = v != null ? v : "", i -> i.tree)
        .documentation("Skill tree asset id to take away — the FILENAME, which is case-sensitive.").add()
        .append(new KeyedCodec<>("Trees", Codec.STRING_ARRAY),
            (i, v) -> i.trees = v != null ? v : new String[0], i -> i.trees)
        .documentation("Several ids at once.").add()
        .<Boolean>append(new KeyedCodec<>("Refund", Codec.BOOLEAN),
            (i, v) -> i.refund = v != null && v, i -> i.refund)
        .documentation("Hand back the points spent in the tree. Default false.").add()
        .build();

    private String tree = "";
    private String[] trees = new String[0];
    private boolean refund;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = SkillTreeInteractions.user(context);
        if (entity == null)
        {
            SkillTreeInteractions.fail(context);
            return;
        }

        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();

        int revoked = 0;
        revoked += revoke(commandBuffer, entity, this.tree) ? 1 : 0;
        for (String id : this.trees) revoked += revoke(commandBuffer, entity, id) ? 1 : 0;

        if (revoked == 0)
        {
            SkillTreeInteractions.fail(context);
            SkillTreeInteractions.tell(commandBuffer, entity, "You have no such discipline to give up.");
        }
    }

    /**
     * One id: priced BEFORE the revoke and refunded after, because the spend is only knowable while
     * the ranks are still recorded — {@code revokeTree} is what erases them.
     */
    private boolean revoke(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, @Nullable String treeId)
    {
        if (treeId == null || treeId.isEmpty()) return false;

        SkillTreeComponent progress = commandBuffer.getComponent(entity, SkillTreeComponent.getComponentType());
        if (progress == null || !progress.hasTree(treeId)) return false;

        // Both pools, because a NODE may override the tree's — an innate tree whose head costs
        // ordinary skill points is the shape this exists for, and refunding only the tree's pool
        // would quietly eat the other.
        int skill = this.refund ? SkillTreeService.spentIn(progress, treeId, SkillTreeComponent.POOL_SKILL) : 0;
        int innate = this.refund ? SkillTreeService.spentIn(progress, treeId, SkillTreeComponent.POOL_INNATE) : 0;

        SkillTreeService.revokeTree(commandBuffer.getStore(), commandBuffer, entity, treeId);

        if (skill > 0) SkillTreeService.givePoints(commandBuffer.getStore(), commandBuffer, entity, SkillTreeComponent.POOL_SKILL, skill);
        if (innate > 0) SkillTreeService.givePoints(commandBuffer.getStore(), commandBuffer, entity, SkillTreeComponent.POOL_INNATE, innate);
        return true;
    }
}
