package me.antir.abilityframework.builtin.skillTree.data.nodes;

import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.data.SkillTreeData;
import me.antir.abilityframework.builtin.skillTree.data.effect.ISkillNodeEffect;

import javax.annotation.Nullable;

/**
 * What the skill-tree runtime needs from a node, independent of how the node is shaped. Node kinds
 * are registered under a {@code "Type"} key (see {@link SkillTreeData#registerNodeType}), so a
 * downstream project can add its own kind without the service, the sweep or the UI learning about
 * it.
 *
 * <p><b>Everything is addressed by RANK.</b> A node that cannot level answers every rank query as
 * if the rank were 1 — that is deliberately not an {@code instanceof} decision at the call site:
 * the service asks {@code costFor(next)} and gets an answer whichever kind it is holding. Only
 * {@link LevelableNode} actually stores an array; a simple node stores one cost and
 * one effect and ignores the argument.
 */
public interface ISkillNode
{
    /** How a node with several parents reads them: every one owned, or any one of them. */
    enum ParentMode { ALL, ANY }

    // ======================== IDENTITY / LAYOUT ========================
    /**
     * Stable key other nodes and requirements address this node by, falling back to the display
     * name when none was authored. Authoring an {@code "Id"} is what lets the display text be
     * reworded without silently breaking every {@code ParentNodes} entry pointing at it.
     */
    @Nullable
    String getId();

    @Nullable
    String getDisplayName();

    @Nullable
    String getDescription();

    @Nullable
    String getIconPath();

    /**
     * Names of the parent nodes, as authored. Resolved to {@link #getParentIndices()} by
     * {@link SkillTreeData#register}; empty means "root".
     *
     * <p>A node may name SEVERAL parents — each one draws its own edge and, under the default
     * {@link ParentMode#ALL}, each one must be owned before the node opens. That is the difference
     * between a prerequisite and a mere {@code Requirement}: parents are part of the picture.
     */
    String[] getParentNames();

    /** The first parent's name, or null for a root. Convenience for single-parent call sites. */
    @Nullable
    default String getParentName() {
        return getParentNames().length > 0 ? getParentNames()[0] : null;
    }

    /** Array position within the owning tree, assigned by {@link SkillTreeData#register}. */
    int getNodeIndex();

    /** Every parent's index, in authored order. Empty for a root. */
    int[] getParentIndices();

    /** Whether all parents must be owned, or any one of them. */
    ParentMode getParentMode();

    /** First parent's index, or -1 for a root — the spine the layout hangs the node from. */
    default int getParentIndex() {
        return getParentIndices().length > 0 ? getParentIndices()[0] : -1;
    }

    /**
     * Layer the node is pinned to, or -1 to let the layout compute it. The escape hatch for a tree
     * whose automatic shape reads badly.
     */
    default int getRow() {
        return -1;
    }

    /** Slot within the layer, or -1 for computed. */
    default int getColumn() {
        return -1;
    }

    boolean isRoot();

    boolean isLeaf();

    int[] getChildIndices();

    /** Owned from the start, without purchase. */
    boolean isStartUnlocked();

    // ======================== LAYOUT ========================
    // Every node is drawn, so position is part of the contract rather than a detail of one kind.
    int getUiX();

    int getUiY();

    // ======================== REGISTRATION WRITE-BACK ========================
    // Called only by SkillTreeData.register(), which computes the graph and the layout. Kept on the
    // interface (rather than reaching into a concrete class) so a custom node kind participates in
    // registration without SkillTreeData knowing its type.

    void setNodeIndex(int nodeIndex);

    void setParentIndices(int[] parentIndices);

    /** Single-parent convenience; -1 clears the node back to a root. */
    default void setParentIndex(int parentIndex) {
        setParentIndices(parentIndex >= 0 ? new int[] { parentIndex } : new int[0]);
    }

    void setChildIndices(int[] childIndices);

    void setStartUnlocked(boolean startUnlocked);

    void setUiPosition(int uiX, int uiY);

    // ======================== GATING ========================
    /**
     * Gates that apply to EVERY rank of this node. A levelable node's per-rank gates are returned
     * by {@link #requirementsFor(int)} instead, and both must pass.
     */
    IRequirement[] getRequirements();

    /** True when the UI should not spell out which requirements are unmet. */
    boolean isHideRequirements();

    /**
     * True when ranks the player cannot yet reach should be hidden ENTIRELY rather than shown
     * locked — no pips, no "Lvl. N grants", no preview, and a node that reads as finished at the
     * top of what is currently open to it.
     *
     * <p>This is for the handful of PILLAR nodes whose ladder is deliberately staged out of sight:
     * a raw-attribute node whose upper tiers belong to a rank the character has not earned. An
     * ordinary node leaves its locked ranks visible, because "this rank needs Dash level 2" is a
     * goal to work toward rather than something to conceal. Off by default: hiding is the special
     * case and has to be asked for.
     */
    default boolean isHideLockedRanks() {
        return false;
    }

    /**
     * Which point pool this node is bought from ({@code "Skill"} / {@code "Innate"}), or empty to
     * take the tree's own. An innate tree's HEAD uses it to cost ordinary skill points while
     * everything below it still costs innate ones — the head is how a character invests in a
     * technique, and what it pays out is the currency the technique's own branches spend.
     */
    default String getPointPool() {
        return "";
    }

    // ======================== RANKS ========================
    /** Highest buyable rank; 1 for a node that cannot level. */
    int getMaxLevel();

    /**
     * Id of the {@link SkillTreeService.RankSource} this node's
     * rank is READ from, or null for the ordinary case where the rank is bought and recorded.
     */
    @Nullable
    default String getRankSource() {
        return null;
    }

    /** Argument handed to that source — which technique, which reputation. Defaults to the node id. */
    @Nullable
    default String getRankSourceId() {
        return getId();
    }

    /** False for a node the player can never buy (see {@link MirrorNode}). */
    default boolean isPurchasable() {
        return true;
    }

    /** Convenience for {@code getMaxLevel() > 1}. */
    default boolean isLevelable() {
        return getMaxLevel() > 1;
    }

    /** Point price of the given rank. A non-levelable node ignores the argument. */
    int costFor(int level);

    /** Gates specific to the given rank, on TOP of {@link #getRequirements()}. */
    IRequirement[] requirementsFor(int level);

    /**
     * Effects applied when the given rank is bought — an ARRAY, because one node commonly grants
     * several things at once (an ability plus the stat bump that goes with it). Most nodes author
     * exactly one; that is a data decision, not a structural one.
     *
     * <p>Ranks STACK: rank 2's effects land on top of rank 1's rather than replacing them.
     *
     * @return never null; empty when the rank grants nothing.
     */
    ISkillNodeEffect[] effectsFor(int level);
}
