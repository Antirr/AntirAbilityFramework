package me.antir.abilityframework.builtin.skillTree.api.events;

import com.hypixel.hytale.component.system.EcsEvent;
import me.antir.abilityframework.builtin.skillTree.data.SkillTreeData;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Fired the FIRST time a paid node becomes buyable for an entity — its parent is unlocked and
 * every one of its {@code Requirements} now passes. This is the "you've earned the right to spend
 * points on this" signal, not the purchase itself; the player still has to buy it.
 *
 * <p>Fires once per node per entity: the sweep records the announcement on the entity's skill-tree
 * component so later sweeps stay quiet, which matters because the sweep re-runs on every attribute
 * change and ability level-up. A levelable node's announcement is cleared when it gains a rank, so
 * each rank announces once.
 *
 * <p>Free nodes never fire this — they are auto-bought on becoming available and announce
 * themselves through {@link SkillNodeUnlockedEvent} instead.
 */
public class SkillNodeRequirementsMetEvent extends EcsEvent
{
    @Nonnull public final String treeId;
    /** The node itself, so a listener never has to resolve it back out of the tree. */
    @Nonnull public final ISkillNode node;
    /** Point cost of the rank that just became reachable. */
    public final int cost;

    public SkillNodeRequirementsMetEvent(@Nonnull String treeId, @Nonnull ISkillNode node, int cost)
    {
        this.treeId = treeId;
        this.node = node;
        this.cost = cost;
    }

    @Nonnull public ISkillNode getNode() { return node; }

    public int getNodeIndex() { return node.getNodeIndex(); }

    @Nullable public String getNodeName() { return node.getDisplayName(); }

    @Nullable public SkillTreeData getTree() { return SkillTreeData.getTree(treeId); }
}
