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


/**
 * Hands over one or more nodes of a tree on use — the technique scrap, the boss drop, the quest
 * payout that skips the ladder.
 *
 * <pre>
 * "Interactions": { "Primary": { "Interactions": [
 *   { "Type": "UnlockSkillTreeNode", "Tree": "Sword", "Node": "Riposte" } ] } }
 *
 * { "Type": "UnlockSkillTreeNode", "Tree": "Sword", "Nodes": [ "Riposte", "Lunge" ] }
 * { "Type": "UnlockSkillTreeNode", "Tree": "Sword", "Node": "Riposte", "Level": 3 }
 * { "Type": "UnlockSkillTreeNode", "Tree": "Sword", "Indices": [ 3, 7 ], "Purchase": true }
 * </pre>
 *
 * <h2>Nodes are named, not numbered</h2>
 * {@code Node}/{@code Nodes} take a node's authored {@code Id}. {@code Index}/{@code Indices} take
 * its position and exist for the trees that predate ids and for tooling; an author choosing between
 * them should always choose the name, because an index moves the moment a node is inserted above it
 * and nothing will tell you it did.
 *
 * <h2>Given, not bought</h2>
 * The default is {@link SkillTreeService#unlock} — no cost, no parent gate, no requirements. That is
 * what a reward is, and expressing it as a purchase would mean granting the points first and letting
 * them be spent on something else in between. {@code "Purchase": true} switches to
 * {@link SkillTreeService#purchase} instead, for the trainer that sells you the rank you already
 * qualify for and charges you for it.
 *
 * <p>Fails when nothing was unlocked — every node already held, unknown ids, or a purchase the user
 * cannot afford — so an authored {@code "Failed"} branch can keep the item.
 */
public class UnlockSkillTreeNodeInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<UnlockSkillTreeNodeInteraction> CODEC = BuilderCodec
        .builder(UnlockSkillTreeNodeInteraction.class, UnlockSkillTreeNodeInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Tree", Codec.STRING, true),
            (i, v) -> i.tree = v != null ? v : "", i -> i.tree)
        .documentation("Skill tree the nodes belong to — the FILENAME, which is case-sensitive.").add()
        .append(new KeyedCodec<>("Node", Codec.STRING),
            (i, v) -> i.node = v != null ? v : "", i -> i.node)
        .documentation("A node's authored Id.").add()
        .append(new KeyedCodec<>("Nodes", Codec.STRING_ARRAY),
            (i, v) -> i.nodes = v != null ? v : new String[0], i -> i.nodes)
        .documentation("Several node ids at once.").add()
        .<Integer>append(new KeyedCodec<>("Index", Codec.INTEGER),
            (i, v) -> i.index = v != null ? v : -1, i -> i.index)
        .documentation("A node by POSITION instead of by id. Prefer \"Node\" — an index moves when a node is inserted.").add()
        .append(new KeyedCodec<>("Indices", Codec.INT_ARRAY),
            (i, v) -> i.indices = v != null ? v : new int[0], i -> i.indices)
        .documentation("Several node positions at once.").add()
        .<Integer>append(new KeyedCodec<>("Level", Codec.INTEGER),
            (i, v) -> i.level = v != null ? Math.max(1, v) : 1, i -> i.level)
        .documentation("Rank to bring each node up to, clamped to its maximum. Default 1. Ignored when Purchase is set, "
            + "which always buys exactly the next rank.").add()
        .<Boolean>append(new KeyedCodec<>("Purchase", Codec.BOOLEAN),
            (i, v) -> i.purchase = v != null && v, i -> i.purchase)
        .documentation("Spend the user's own points and honour the node's gates, instead of granting it outright. "
            + "Default false.").add()
        .<Boolean>append(new KeyedCodec<>("GrantTree", Codec.BOOLEAN),
            (i, v) -> i.grantTree = v == null || v, i -> i.grantTree)
        .documentation("Put the tree on the user's tab strip first, if it is not already. Default true — a node in a "
            + "tree you cannot open is a reward nobody can see.").add()
        .build();

    private String tree = "";
    private String node = "";
    private String[] nodes = new String[0];
    private int index = -1;
    private int[] indices = new int[0];
    private int level = 1;
    private boolean purchase;
    private boolean grantTree = true;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = SkillTreeInteractions.user(context);
        if (entity == null || this.tree.isEmpty())
        {
            SkillTreeInteractions.fail(context);
            return;
        }

        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();

        // Before the nodes, and unconditionally: a purchase reads the tree's pool, and a grant into a
        // tree the user cannot open would be invisible.
        if (this.grantTree) SkillTreeService.grantTree(commandBuffer.getStore(), commandBuffer, entity, this.tree);

        int unlocked = 0;
        unlocked += apply(commandBuffer, entity, SkillTreeService.nodeIndexOf(this.tree, this.node));
        for (String id : this.nodes) unlocked += apply(commandBuffer, entity, SkillTreeService.nodeIndexOf(this.tree, id));
        if (this.index >= 0) unlocked += apply(commandBuffer, entity, this.index);
        for (int at : this.indices) unlocked += apply(commandBuffer, entity, at);

        if (unlocked == 0)
        {
            SkillTreeInteractions.fail(context);
            SkillTreeInteractions.tell(commandBuffer, entity, this.purchase
                ? "You cannot buy that yet."
                : "You already know everything this would teach.");
        }
    }

    /** One node index, by whichever of the two routes this interaction was authored for. */
    private int apply(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, int nodeIndex)
    {
        if (nodeIndex < 0) return 0;

        if (this.purchase)
            return SkillTreeService.purchase(commandBuffer.getStore(), commandBuffer, entity, this.tree, nodeIndex) ? 1 : 0;

        return SkillTreeService.unlock(commandBuffer.getStore(), commandBuffer, entity, this.tree, nodeIndex, this.level) > 0 ? 1 : 0;
    }
}
