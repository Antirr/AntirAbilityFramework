package me.antir.abilityframework.builtin.skillTree.api;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.EcsEvent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.skillTree.data.nodes.MirrorNode;
import me.antir.abilityframework.builtin.skillTree.data.SkillTreeData;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;
import me.antir.abilityframework.builtin.skillTree.data.effect.ISkillNodeEffect;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;
import me.antir.abilityframework.builtin.skillTree.api.events.SkillNodeRequirementsMetEvent;
import me.antir.abilityframework.builtin.skillTree.api.events.SkillNodeUnlockedEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The single authority on what a skill node's state is and whether it may be bought. Both the
 * tree UI and the auto-buy sweep read it, so a node can never look purchasable in one place and
 * be refused in the other — which is exactly what happened while this rule lived inside the
 * page's own {@code computeNodeState}.
 *
 * <p>The rule, in order: a node already unlocked stays {@link NodeState#UNLOCKED}; otherwise its
 * parent must be unlocked (roots are always past this), and then every one of its
 * {@code Requirements} must be met. Failing the parent gate is {@link NodeState#LOCKED} — a
 * structural "not yet on your path". Passing it but failing a requirement is
 * {@link NodeState#REQUIREMENTS_UNMET}, which the UI renders differently because it is a goal
 * the player can work toward rather than a dead end.
 */
public final class SkillTreeService
{
    /**
     * How a node presents right now. Ordered from least to most reachable so a UI can compare.
     */
    public enum NodeState
    {
        /** Parent not unlocked yet — not on the player's path at all. */
        LOCKED,
        /** On the path, but one or more Requirements are unmet. */
        REQUIREMENTS_UNMET,
        /** Buyable, points permitting. */
        AVAILABLE,
        /** Already owned. */
        UNLOCKED
    }

    /**
     * Extension point for game-specific "they already have this by other means" rules — a node
     * granting an ability the player unlocked through a quest, an innate technique they were born
     * with, and so on. Consulted only when the node is not recorded as purchased.
     *
     * <p>Lives here rather than in the UI so the auto-buy sweep honours the same rule; without it
     * a free node would be bought again for something the player already owns.
     */
    public interface UnlockOracle
    {
        boolean isAlreadyUnlocked(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String treeId, ISkillNode node);
    }

    /**
     * Supplies the rank of a node that mirrors progress earned OUTSIDE the tree — an innate
     * technique's mastery being the case this was built for. Registered by id; a
     * {@link MirrorNode} names the id it reads.
     */
    public interface RankSource
    {
        /** Current rank for this entity, 0 when it has none. */
        int rank(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String sourceId);
    }

    private static final List<UnlockOracle> ORACLES = new CopyOnWriteArrayList<>();
    private static final Map<String, RankSource> RANK_SOURCES = new ConcurrentHashMap<>();

    /** Re-entrancy guard for {@link #sweep} (see the note there). */
    private static final ThreadLocal<Boolean> SWEEPING = new ThreadLocal<>();

    private SkillTreeService() {}

    /** Registers a game-specific unlock oracle; call at module setup. */
    public static void registerOracle(UnlockOracle oracle)
    {
        if (oracle != null) ORACLES.add(oracle);
    }

    /** Registers a rank source a {@code Mirror} node can read; call at module setup. */
    public static void registerRankSource(String id, RankSource source)
    {
        if (id != null && !id.isEmpty() && source != null) RANK_SOURCES.put(id, source);
    }

    /**
     * The rank a mirroring node currently shows, or -1 when the node does not mirror anything (or
     * names a source nobody registered — which reads as "no progress" rather than as an error, so a
     * tree authored against a module that is not deployed simply sits at zero).
     */
    private static int mirroredRank(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, ISkillNode node)
    {
        String sourceId = node.getRankSource();
        if (sourceId == null) return -1;

        RankSource source = RANK_SOURCES.get(sourceId);
        if (source == null) return 0;

        return Math.max(0, Math.min(node.getMaxLevel(), source.rank(store, commandBuffer, entity, node.getRankSourceId())));
    }

    // ======================== STATE ========================
    /** Whether the entity already owns this node (purchased, start-unlocked, or by an oracle). */
    public static boolean isUnlocked(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String treeId, ISkillNode node)
    {
        return isUnlocked(store, commandBuffer, entity, treeId, node, read(store, commandBuffer, entity));
    }

    /** As above, reusing an already-fetched progress component (the sweep holds one). */
    private static boolean isUnlocked(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity,
                                      String treeId, ISkillNode node, @Nullable SkillTreeComponent progress)
    {
        // A mirroring node is "owned" once the thing it mirrors has any rank at all — that is what
        // makes it usable as the head of a tree, with the branches under it gating on how far it has
        // actually come.
        int mirrored = mirroredRank(store, commandBuffer, entity, node);
        if (mirrored >= 0) return mirrored >= 1;

        if (node.isStartUnlocked()) return true;
        if (progress != null && progress.isNodeUnlocked(treeId, node.getNodeIndex())) return true;

        for (UnlockOracle oracle : ORACLES)
            if (oracle.isAlreadyUnlocked(store, commandBuffer, entity, treeId, node)) return true;

        return false;
    }

    public static NodeState nodeState(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String treeId, ISkillNode node)
    {
        return nodeState(store, commandBuffer, entity, treeId, node, read(store, commandBuffer, entity), null);
    }

    /**
     * Core state rule, reusing a fetched progress component and (optionally) a shared
     * {@link RequirementContext} — one context per sweep rather than one per node, which is how that
     * class documents itself as being used.
     */
    private static NodeState nodeState(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity,
                                       String treeId, ISkillNode node, @Nullable SkillTreeComponent progress, @Nullable RequirementContext shared)
    {
        // A mirroring node is never bought: it is finished at its top rank and "still climbing"
        // below that, which is exactly the pair of states its branches read.
        int mirrored = mirroredRank(store, commandBuffer, entity, node);
        if (mirrored >= 0)
            return mirrored >= node.getMaxLevel() ? NodeState.UNLOCKED : NodeState.REQUIREMENTS_UNMET;

        boolean owned = isUnlocked(store, commandBuffer, entity, treeId, node, progress);
        int held = progress != null ? progress.getNodeLevel(treeId, node.getNodeIndex()) : 0;
        // Owned by an oracle / start-unlocked rather than by purchase still counts as rank 1.
        if (owned && held == 0) held = 1;

        // A levelled node is only finished at its top rank; below that it is still buyable, and the
        // rank being evaluated is the NEXT one.
        if (owned && held >= node.getMaxLevel()) return NodeState.UNLOCKED;

        SkillTreeData tree = SkillTreeData.getTree(treeId);
        if (tree == null) return NodeState.LOCKED;

        if (!parentsSatisfied(store, commandBuffer, entity, treeId, node, tree, progress))
            return NodeState.LOCKED;

        return levelRequirementsMet(store, commandBuffer, entity, node, held + 1, shared) ? NodeState.AVAILABLE : NodeState.REQUIREMENTS_UNMET;
    }

    /**
     * The structural gate: a node with several parents needs every one of them owned, or any one,
     * per its {@link ISkillNode.ParentMode}. A root is past it vacuously.
     *
     * <p>A parent that cannot be resolved counts as NOT owned — a broken link leaves the node
     * unreachable rather than silently free.
     */
    private static boolean parentsSatisfied(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity,
                                            String treeId, ISkillNode node, SkillTreeData tree, @Nullable SkillTreeComponent progress)
    {
        int[] parents = node.getParentIndices();
        if (parents.length == 0) return true;

        boolean any = node.getParentMode() == ISkillNode.ParentMode.ANY;
        for (int parentIndex : parents)
        {
            ISkillNode parent = tree.getNode(parentIndex);
            boolean owned = parent != null && isUnlocked(store, commandBuffer, entity, treeId, parent, progress);
            if (any && owned) return true;
            if (!any && !owned) return false;
        }
        return !any;
    }

    /**
     * Rank currently held, 0 when unowned. Oracle/start-unlocked ownership reads as rank 1, and a
     * mirroring node reports whatever its source says — which is what lets a {@code SkillNode}
     * requirement gate on "technique level 4" through the very same call it uses for a bought rank.
     */
    public static int heldLevel(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String treeId, ISkillNode node)
    {
        int mirrored = mirroredRank(store, commandBuffer, entity, node);
        if (mirrored >= 0) return mirrored;

        SkillTreeComponent progress = read(store, commandBuffer, entity);
        int held = progress != null ? progress.getNodeLevel(treeId, node.getNodeIndex()) : 0;
        if (held > 0) return held;
        return isUnlocked(store, commandBuffer, entity, treeId, node, progress) ? 1 : 0;
    }

    /** The rank a purchase would buy next: 1 for an unowned node, held+1 while it can still level. */
    public static int nextLevel(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String treeId, ISkillNode node)
    {
        SkillTreeComponent progress = read(store, commandBuffer, entity);
        int held = progress != null ? progress.getNodeLevel(treeId, node.getNodeIndex()) : 0;
        return Math.min(held + 1, node.getMaxLevel());
    }

    /**
     * The context a gate is tested against.
     *
     * <p>One accessor, not two: the command buffer when the caller is inside a system, so a gate
     * sees what this tick has already written, and the store otherwise. That is the rule every
     * entry point in the framework follows, and {@code SkillNodeRequirement} splits it back apart
     * for the one call that still wants the pair.
     *
     * <p>Cheap enough to build per call — three fields — but callers that test many nodes in a row
     * still pass one down, because the alternative is one allocation per node per sweep.
     */
    private static RequirementContext context(Store<EntityStore> store,
                                              @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity)
    {
        return new RequirementContext().begin(commandBuffer != null ? commandBuffer : store, entity,
            store.getExternalData().getWorld().getTick());
    }

    /**
     * Requirements for one rank: the node's own gate applies to every rank, the rank's own gate
     * only to it. That way a shared prerequisite is authored once and each rank adds what it needs.
     */
    private static boolean levelRequirementsMet(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                                Ref<EntityStore> entity, ISkillNode node, int level, @Nullable RequirementContext shared)
    {
        RequirementContext ctx = shared;
        if (ctx == null)
        {
            ctx = context(store, commandBuffer, entity);
        }

        // The node's own gates apply to every rank; the rank's gates apply only to it.
        for (IRequirement requirement : node.getRequirements())
            if (!requirement.isMet(ctx)) return false;

        for (IRequirement requirement : node.requirementsFor(level))
            if (!requirement.isMet(ctx)) return false;

        return true;
    }

    /** True when every one of the node's Requirements passes (vacuously true when it has none). */
    public static boolean requirementsMet(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, ISkillNode node)
    {
        return requirementsMet(store, commandBuffer, entity, node, null);
    }

    /**
     * Which point pool buying this node draws from: its own declared pool, or the tree's. UI has to
     * agree with {@link #purchase} on this or the button prices a purchase against the wrong pool.
     */
    public static String poolOf(ISkillNode node, String treeId)
    {
        String declared = node.getPointPool();
        return declared == null || declared.isEmpty()
                ? SkillTreeComponent.poolFor(treeId)
                : SkillTreeComponent.normalisePool(declared);
    }

    /**
     * Whether the TREE itself is this entity's to see. A tree with no requirements belongs to
     * everyone; one that gates on a trait or a body belongs only to those who have it, and callers
     * building a tab strip should leave the rest out rather than showing them locked.
     */
    public static boolean treeAvailable(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                        Ref<EntityStore> entity, SkillTreeData tree)
    {
        IRequirement[] requirements = tree.getRequirements();
        if (requirements.length == 0) return true;

        RequirementContext ctx = context(store, commandBuffer, entity);
        for (IRequirement requirement : requirements)
            if (!requirement.isMet(ctx)) return false;

        return true;
    }

    private static boolean requirementsMet(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                           Ref<EntityStore> entity, ISkillNode node, @Nullable RequirementContext shared)
    {
        IRequirement[] requirements = node.getRequirements();
        if (requirements.length == 0) return true;

        RequirementContext ctx = shared;
        if (ctx == null)
        {
            ctx = context(store, commandBuffer, entity);
        }
        for (IRequirement requirement : requirements)
            if (!requirement.isMet(ctx)) return false;

        return true;
    }

    /** One gate the node presents, and whether the entity passes it right now. */
    public record RequirementStatus(IRequirement requirement, boolean met) {}

    /**
     * The node's requirements that are NOT currently met — what the UI lists under a
     * requirements-unmet node. Returns empty when the node hides its requirements, so callers
     * cannot accidentally leak a deliberately secret gate.
     */
    public static List<IRequirement> unmetRequirements(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, ISkillNode node) {
        return unmetRequirements(store, commandBuffer, entity, node, 1);
    }

    /** As above for one specific rank — the node's own gates plus that rank's. */
    public static List<IRequirement> unmetRequirements(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, ISkillNode node, int level)
    {
        List<IRequirement> unmet = new ArrayList<>();
        for (RequirementStatus status : requirementStatuses(store, commandBuffer, entity, node, level))
            if (!status.met()) unmet.add(status.requirement());

        return unmet;
    }

    /**
     * Every gate on the given rank, met ones included — the checklist the detail panel draws. Empty
     * when the node hides its requirements, for the same reason {@link #unmetRequirements} is.
     */
    public static List<RequirementStatus> requirementStatuses(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                                             Ref<EntityStore> entity, ISkillNode node, int level)
    {
        List<RequirementStatus> statuses = new ArrayList<>();
        if (node.isHideRequirements()) return statuses;

        IRequirement[] shared = node.getRequirements();
        IRequirement[] rank = node.requirementsFor(Math.max(1, level));
        if (shared.length == 0 && rank.length == 0) return statuses;

        RequirementContext ctx = context(store, commandBuffer, entity);
        for (IRequirement requirement : shared)
            statuses.add(new RequirementStatus(requirement, requirement.isMet(ctx)));

        for (IRequirement requirement : rank)
            statuses.add(new RequirementStatus(requirement, requirement.isMet(ctx)));

        return statuses;
    }

    // ======================== PURCHASE ========================
    /**
     * Buys the node if it is AVAILABLE and the player can afford it, spending the points and
     * firing {@link SkillNodeUnlockedEvent} (whose handler applies the node's effect).
     *
     * @return true when the purchase happened.
     */
    public static boolean purchase(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String treeId, int nodeIndex)
    {
        SkillTreeData tree = SkillTreeData.getTree(treeId);
        if (tree == null) return false;

        return purchase(store, commandBuffer, entity, treeId, nodeIndex, read(store, commandBuffer, entity));
    }

    /**
     * As above, against an already-held progress component.
     *
     * <p>The sweep MUST pass its own instance. Re-reading here returned a second (buffered) copy,
     * so a purchase landed on that copy and the sweep's view still showed the node as buyable —
     * it bought the same node forever and hung the tick. Any caller that both reads progress and
     * calls purchase has to share one instance.
     */
    private static boolean purchase(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity,
                                    String treeId, int nodeIndex, @Nullable SkillTreeComponent progress)
    {
        SkillTreeData tree = SkillTreeData.getTree(treeId);
        if (tree == null) return false;

        ISkillNode node = tree.getNode(nodeIndex);
        if (node == null) return false;
        if (progress == null) return false;
        // A mirroring node has no rank to sell — buying it would spend a point and record a level
        // nothing reads.
        if (!node.isPurchasable()) return false;
        if (nodeState(store, commandBuffer, entity, treeId, node, progress, null) != NodeState.AVAILABLE) return false;

        // Buy the NEXT rank, at that rank's price — not the node's top-level cost, which for a
        // levelled node is only a fallback for rank 1.
        int level = Math.min(progress.getNodeLevel(treeId, nodeIndex) + 1, node.getMaxLevel());
        int cost = node.costFor(level);
        // The NODE's pool, which is the tree's unless it overrides — an innate tree's head is bought
        // with ordinary skill points even though everything under it costs innate ones.
        String pool = poolOf(node, treeId);
        if (progress.getPointsIn(pool) < cost) return false;

        progress.spendPointsIn(pool, cost);
        progress.setNodeLevel(treeId, nodeIndex, level);
        // A node that gains a rank may qualify for its next announcement afresh.
        if (level < node.getMaxLevel()) progress.clearAnnounced(treeId, nodeIndex);
        write(store, commandBuffer, entity, progress);

        invoke(store, commandBuffer, entity, new SkillNodeUnlockedEvent(treeId, node, level));
        return true;
    }

    // ======================== GRANTS ========================
    /**
     * Puts a tree on the entity's tab strip, attaching the progress component if it has none.
     *
     * <p>The counterpart of {@link #revokeTree}, and the supported way to say "this entity now has
     * this discipline": being granted IS the gate a tree is viewed behind, so a tree the content never
     * grants is a tree nobody can open however many nodes it has.
     *
     * <p>An id naming no LOADED tree is recorded anyway. A tree asset can legitimately arrive after
     * the thing that hands it out — a content pack loading later, a mod adding the file — and a grant
     * already on the component is exactly what makes the tab appear when it does. Refusing here would
     * turn a load-order accident into permanent damage; a caller that wants to warn about a typo asks
     * {@link SkillTreeData#getTree} itself.
     *
     * @return true when something actually changed, so a caller can read false as "already had it"
     */
    public static boolean grantTree(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                    Ref<EntityStore> entity, @Nullable String treeId)
    {
        if (treeId == null || treeId.isEmpty()) return false;

        SkillTreeComponent progress = ensure(store, commandBuffer, entity);
        if (progress.hasTree(treeId)) return false;

        progress.grantTree(treeId);
        write(store, commandBuffer, entity, progress);

        // A tree arriving can make its free roots buyable immediately, and the sweep is what grants
        // those. Without this the player would own a tree whose first row sat unbought until some
        // unrelated attribute change happened to wake one.
        sweepWith(store, commandBuffer, entity, progress);
        return true;
    }

    /**
     * Hands a node over OUTRIGHT — no cost, no parent gate, no requirements — and applies its effects.
     *
     * <p>{@link #purchase} is the player spending points on something they qualified for; this is the
     * world giving it to them, which is a different act and should not have to be expressed as the
     * first. A quest payout, a boss drop and a starting kit all want a node with its effects applied
     * and nothing checked, and routing those through purchase would mean either granting the points
     * first — and letting them be spent elsewhere — or waiving the gates inside the one method whose
     * whole job is enforcing them.
     *
     * <p>Ranks are applied one at a time, lowest first, because each rank's effects are its own:
     * jumping straight to rank three would skip the two below it and leave most of what the node
     * grants unapplied.
     *
     * @param level the rank to reach, clamped to the node's maximum; at or below the rank already held
     *              is nothing to do
     * @return how many ranks were actually applied
     */
    public static int unlock(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                             Ref<EntityStore> entity, String treeId, int nodeIndex, int level)
    {
        SkillTreeData tree = SkillTreeData.getTree(treeId);
        if (tree == null) return 0;

        ISkillNode node = tree.getNode(nodeIndex);
        if (node == null) return 0;

        // A mirroring node has no rank of its own to record — its level IS whatever it mirrors, so a
        // number written here is one nothing ever reads back.
        if (!node.isPurchasable()) return 0;

        SkillTreeComponent progress = ensure(store, commandBuffer, entity);

        int held = progress.getNodeLevel(treeId, nodeIndex);
        int target = Math.min(Math.max(1, level), node.getMaxLevel());
        if (target <= held) return 0;

        // Otherwise the entity owns a node inside a tree they cannot open.
        if (!progress.hasTree(treeId)) progress.grantTree(treeId);

        for (int rank = held + 1; rank <= target; rank++)
        {
            progress.setNodeLevel(treeId, nodeIndex, rank);
            // A node that gained a rank may qualify for its next announcement afresh.
            if (rank < node.getMaxLevel()) progress.clearAnnounced(treeId, nodeIndex);
            write(store, commandBuffer, entity, progress);
            invoke(store, commandBuffer, entity, new SkillNodeUnlockedEvent(treeId, node, rank));
        }

        // Owning a node can satisfy the parent gate of a free one below it.
        sweepWith(store, commandBuffer, entity, progress);
        return target - held;
    }

    /**
     * Adds points to one pool, attaching the progress component if the entity has none.
     *
     * <p>The pool is a NAME rather than a tree, because which pool a purchase draws from is already a
     * per-NODE question ({@link #poolOf}) and a grant addressed by tree would have to answer it a
     * second, less precise way. Unrecognised names fall to the ordinary skill pool, per
     * {@link SkillTreeComponent#normalisePool}.
     *
     * @param amount points to add; zero or negative is nothing to do, so nobody can quietly take
     *               points away through the verb that gives them
     */
    public static boolean givePoints(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                     Ref<EntityStore> entity, @Nullable String pool, int amount)
    {
        if (amount <= 0) return false;

        SkillTreeComponent progress = ensure(store, commandBuffer, entity);
        progress.grantPointsIn(SkillTreeComponent.normalisePool(pool == null ? "" : pool), amount);
        write(store, commandBuffer, entity, progress);

        // Deliberately no sweep: the sweep buys FREE nodes, and points cannot make a node free. What a
        // newly-affordable node needs is the UI redrawn, which is not this layer's business.
        return true;
    }

    /**
     * The index of a node addressed by its authored {@code Id}, or -1 when the tree has none by that
     * name. Matched case-insensitively; a tree with two nodes sharing an id resolves to the first,
     * which is the order every other walk of the tree reports.
     */
    public static int nodeIndexOf(@Nullable String treeId, @Nullable String nodeId)
    {
        if (treeId == null || nodeId == null || nodeId.isEmpty()) return -1;

        SkillTreeData tree = SkillTreeData.getTree(treeId);
        if (tree == null) return -1;

        for (ISkillNode node : tree.getNodes())
            if (nodeId.equalsIgnoreCase(node.getId())) return node.getNodeIndex();

        return -1;
    }

    /**
     * What the entity has actually SPENT in one tree out of one pool — every rank it holds, priced at
     * the rank's own cost.
     *
     * <p>Priced per rank rather than from the node's headline cost, and per POOL rather than per
     * tree, because both of those are already how a purchase works: a levelled node charges a
     * different price for its third rank than its first, and a node may draw from a pool the tree
     * does not. A refund that got either wrong would quietly create or destroy points.
     *
     * <p>Free ranks — the ones the sweep grants — price at zero and so refund nothing, which is
     * correct: nobody paid for them.
     */
    public static int spentIn(@Nullable SkillTreeComponent progress, @Nullable String treeId, String pool)
    {
        if (progress == null || treeId == null) return 0;

        SkillTreeData tree = SkillTreeData.getTree(treeId);
        if (tree == null) return 0;

        String wanted = SkillTreeComponent.normalisePool(pool);
        int spent = 0;
        for (ISkillNode node : tree.getNodes())
        {
            if (!poolOf(node, treeId).equals(wanted)) continue;

            int held = progress.getNodeLevel(treeId, node.getNodeIndex());
            for (int rank = 1; rank <= held; rank++) spent += node.costFor(rank);
        }
        return spent;
    }

    // ======================== REVOKE ========================
    /**
     * Takes a whole tree away: removes the effects of every rank the entity had bought in it, then
     * drops the tree's progress. Use this rather than {@link SkillTreeComponent#revokeTree} alone —
     * the component cannot reach effects, so calling it directly leaves grants behind.
     *
     * <p>Ranks are removed newest-first so an effect that stacked on an earlier one unwinds in the
     * order it was applied. An effect with no {@code remove} implementation is left alone by design.
     */
    public static void revokeTree(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String treeId)
    {
        SkillTreeComponent progress = read(store, commandBuffer, entity);
        if (progress == null) return;

        SkillTreeData tree = SkillTreeData.getTree(treeId);
        if (tree != null)
        {
            for (ISkillNode node : tree.getNodes())
            {
                int held = progress.getNodeLevel(treeId, node.getNodeIndex());
                for (int level = held; level >= 1; level--)
                {
                    for (ISkillNodeEffect effect : node.effectsFor(level))
                        if (effect != null) effect.remove(entity, store, commandBuffer, node, level);
                }
            }
        }

        progress.revokeTree(treeId);
        write(store, commandBuffer, entity, progress);
    }

    // ======================== SWEEP ========================
    /**
     * Re-evaluates every node of every tree the entity has: buys the free ones that just became
     * available, and announces the paid ones that just became affordable-to-attempt.
     *
     * <p>Runs on the events that can change a requirement's inputs (an attribute changed, an
     * ability levelled, a node was bought) rather than on a tick — requirement inputs only move
     * when something moves them, so polling would be pure waste.
     *
     * <p>Buying a free node can satisfy the parent gate of the next one, so the sweep repeats
     * until a pass buys nothing. The bound is the node count: each pass buys at least one node
     * or stops, and nodes are never un-bought.
     *
     * @return how many nodes were auto-bought.
     */
    public static int sweep(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity)
    {
        // A purchase fires SkillNodeUnlockedEvent, whose handler sweeps again. Through a store
        // (immediate) dispatch that would recurse per node bought; the loop below already cascades
        // free follow-ups itself, so a nested sweep has nothing left to find. Bail out instead.
        SkillTreeComponent progress = read(store, commandBuffer, entity);
        if (progress == null) return 0;

        return sweepWith(store, commandBuffer, entity, progress);
    }

    /**
     * As above against an already-held progress instance, which the grant verbs MUST use.
     *
     * <p>A buffered grant queues its component and cannot read it back in the same tick — a
     * CommandBuffer does not see its own pending writes — so a sweep that re-read would find nothing
     * and the tree's free roots would sit unbought until something unrelated woke them.
     */
    private static int sweepWith(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                 Ref<EntityStore> entity, SkillTreeComponent progress)
    {
        if (Boolean.TRUE.equals(SWEEPING.get())) return 0;

        SWEEPING.set(Boolean.TRUE);
        try
        {
            return sweep0(store, commandBuffer, entity, progress);
        }
        finally
        {
            SWEEPING.remove();
        }
    }

    /**
     * Sweep triggered by an attribute change: skipped entirely unless some granted tree actually
     * has a node whose Requirements read that attribute. Most attribute traffic (combat buffs,
     * regen, movement modifiers) touches nothing any tree gates on, so this turns the common case
     * into a couple of set lookups instead of a full walk of every node.
     */
    public static int sweepForAttribute(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, int attributeIndex)
    {
        SkillTreeComponent progress = read(store, commandBuffer, entity);
        if (progress == null) return 0;

        boolean relevant = false;
        for (String treeId : progress.getGrantedTreeIds())
        {
            SkillTreeData tree = SkillTreeData.getTree(treeId);
            if (tree != null && tree.watchesAttribute(attributeIndex)) { relevant = true; break; }
        }
        if (!relevant) return 0;

        return sweep(store, commandBuffer, entity);
    }

    private static int sweep0(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, SkillTreeComponent progress)
    {
        // One context for the whole sweep (its own docs: "reused across a whole reevaluate sweep"),
        // and one progress component read, rather than both per node.
        RequirementContext ctx = context(store, commandBuffer, entity);

        int bought = 0;
        boolean changed = true;
        while (changed)
        {
            changed = false;
            for (String treeId : new ArrayList<>(progress.getGrantedTreeIds()))
            {
                SkillTreeData tree = SkillTreeData.getTree(treeId);
                if (tree == null) continue;

                for (ISkillNode node : tree.getNodes())
                {
                    // Cheap rejections BEFORE computing state. The dominant case in a mature save
                    // is a paid node already announced: it can never need work again, so evaluating
                    // its requirements and then discarding the result was pure waste.
                    if (!node.isPurchasable()) continue;

                    int held = progress.getNodeLevel(treeId, node.getNodeIndex());
                    if (held >= node.getMaxLevel()) continue; // fully owned (rank 1 of a plain node)

                    // Price of the rank this sweep would actually buy, not the node's headline cost.
                    boolean free = node.costFor(held + 1) == 0;
                    if (!free && progress.isAnnounced(treeId, node.getNodeIndex())) continue;

                    if (nodeState(store, commandBuffer, entity, treeId, node, progress, ctx) != NodeState.AVAILABLE) continue;

                    // Free nodes with their requirements met are granted outright — there is no
                    // decision for the player to make, so making them click is only friction.
                    if (free)
                    {
                        // Shares the sweep's progress instance — see purchase(...)'s note.
                        if (purchase(store, commandBuffer, entity, treeId, node.getNodeIndex(), progress))
                        {
                            bought++;
                            changed = true;
                        }
                        continue;
                    }

                    // Paid node that just became reachable: tell the player once, then remember it
                    // so the next sweep stays quiet.
                    if (progress.markAnnounced(treeId, node.getNodeIndex()))
                    {
                        write(store, commandBuffer, entity, progress);
                        invoke(store, commandBuffer, entity,
                            new SkillNodeRequirementsMetEvent(treeId, node, node.costFor(held + 1)));
                    }
                }
            }
        }
        return bought;
    }

    // ======================== COMPONENT ACCESS ========================
    @Nullable
    private static SkillTreeComponent read(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity)
    {
        return commandBuffer != null
            ? commandBuffer.getComponent(entity, SkillTreeComponent.getComponentType())
            : store.getComponent(entity, SkillTreeComponent.getComponentType());
    }

    /**
     * The entity's progress, freshly made when it has none — so a grant can never be dropped for
     * arriving before whatever would have attached one.
     *
     * <p>A NEW instance rather than {@code ensureAndGetComponent}, and never an add: a CommandBuffer
     * cannot see its own pending attaches, so two grants landing on one entity in one tick would both
     * queue an add and the second flush would take the world thread with it. Every caller here pairs
     * this with {@link #write}, which is an add-or-replace and is the right meaning anyway.
     */
    private static SkillTreeComponent ensure(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                             Ref<EntityStore> entity)
    {
        SkillTreeComponent progress = read(store, commandBuffer, entity);
        return progress != null ? progress : new SkillTreeComponent();
    }

    /** putComponent is illegal inside a system tick, so writes go through the command buffer when there is one. */
    private static void write(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, SkillTreeComponent progress)
    {
        if (commandBuffer != null) commandBuffer.putComponent(entity, SkillTreeComponent.getComponentType(), progress);
        else store.putComponent(entity, SkillTreeComponent.getComponentType(), progress);
    }

    private static void invoke(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, EcsEvent event)
    {
        if (commandBuffer != null) commandBuffer.invoke(entity, event);
        else store.invoke(entity, event);
    }
}
