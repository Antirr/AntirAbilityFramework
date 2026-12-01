package me.antir.abilityframework.builtin.skillTree.api.events;

import com.hypixel.hytale.component.system.EcsEvent;
import me.antir.abilityframework.builtin.skillTree.data.SkillTreeData;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A skill node was bought (or auto-granted). Carries the NODE rather than just its index, so a
 * listener can read its cost, effects and rank without resolving it back out of the tree and
 * null-checking the lookup.
 */
public class SkillNodeUnlockedEvent extends EcsEvent
{
    @Nonnull public final String treeId;
    @Nonnull public final ISkillNode node;
    /** Rank just bought, 1-based. Always 1 for a plain node; a levelable node fires once per rank. */
    public final int level;

    public SkillNodeUnlockedEvent(@Nonnull String treeId, @Nonnull ISkillNode node)
    {
        this(treeId, node, 1);
    }

    public SkillNodeUnlockedEvent(@Nonnull String treeId, @Nonnull ISkillNode node, int level)
    {
        this.treeId = treeId;
        this.node = node;
        this.level = level;
    }

    @Nonnull public ISkillNode getNode() { return node; }

    public int getNodeIndex() { return node.getNodeIndex(); }

    @Nullable public String getNodeName() { return node.getDisplayName(); }

    @Nullable public SkillTreeData getTree() { return SkillTreeData.getTree(treeId); }
}
