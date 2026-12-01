package me.antir.abilityframework.builtin.skillTree.requirement;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability.data.unlock.Signals;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.data.SkillTreeData;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Met when another skill node is owned, optionally at a given RANK — the gate a levelable node's
 * children hang off:
 *
 * <pre>{@code
 * { "Type": "SkillNode", "Node": "Control", "AtLeast": 3 }
 * { "Type": "SkillNode", "Tree": "Cursed_Energy", "Node": "Control", "AtLeast": 3 }
 * { "SkillNode": { "Node": "Control", "AtLeast": 3 } }
 * }</pre>
 *
 * <p>{@code Tree} is optional inside a tree: the owning tree's id is the default while its own file
 * is being read (see {@link #withDefaultTree}). Naming the tree explicitly is what makes a CROSS-tree
 * gate possible ("you may only take this once your innate technique has X"), and what an ability's
 * own {@code Unlock} block must do, since there is no tree around it to default to.
 *
 * <p>Distinct from a plain {@code ParentNode} on purpose. A parent is structural — it draws a line
 * and decides where the node sits — while this is a threshold on that same parent (or on some
 * unrelated node entirely) that the layout says nothing about. Authoring both is the normal case:
 * the parent gives the edge, this gives the rank on it.
 *
 * <p>The node is addressed by id (or display name) rather than index, and resolved on first use:
 * trees register one at a time, so the target tree may not exist yet when this compiles.
 */
public final class SkillNodeRequirement implements IRequirement
{
    /** The authored key and the signal kind, so nothing spells either differently. */
    public static final String KIND = "SkillNode";

    /**
     * The tree a bare {@code SkillNode} gate belongs to while one tree's file is being read.
     *
     * <p>A thread local rather than a parameter because the default has to reach requirements nested
     * inside an {@code Any} or an {@code All}, which the compiler builds without this class being
     * involved. One asset decodes on one thread, so the window is exactly the tree that opened it —
     * and {@link #withDefaultTree} is the only thing that opens one.
     */
    private static final ThreadLocal<String> DEFAULT_TREE = new ThreadLocal<>();

    private final String treeId;
    private final String nodeId;
    private final int atLeast;
    private final String signal;

    /** Resolved lazily — see the class note on registration order. */
    private int nodeIndex = -1;
    private boolean resolved;

    private SkillNodeRequirement(String treeId, String nodeId, int atLeast)
    {
        this.treeId = treeId;
        this.nodeId = nodeId;
        this.atLeast = Math.max(1, atLeast);
        this.signal = signal(treeId, nodeId);
    }

    /** The signal raised when a node's held rank moves. */
    public static String signal(String treeId, String nodeId) {
        return Signals.of(KIND, treeId + '/' + nodeId);
    }

    /** Adds the kind to the unlock vocabulary. Called once, from {@code SkillTreesModule}. */
    public static void register() {
        AbilityVocabulary.registerRequirement(KIND, SkillNodeRequirement::compile);
    }

    /**
     * Runs {@code body} with {@code treeId} as the default for any {@code SkillNode} gate compiled
     * inside it. Wrapped around one tree asset's decode, and unwound on the way out so a decode that
     * threw cannot leave the next asset inheriting a tree it has nothing to do with.
     */
    public static <T> T withDefaultTree(@Nullable String treeId, java.util.function.Supplier<T> body)
    {
        String previous = DEFAULT_TREE.get();
        if (treeId != null && !treeId.isEmpty()) DEFAULT_TREE.set(treeId);
        try
        {
            return body.get();
        }
        finally
        {
            if (previous != null) DEFAULT_TREE.set(previous);
            else DEFAULT_TREE.remove();
        }
    }

    @Nullable
    public static IRequirement compile(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String nodeId = config != null ? Bson.str(config, "Node", "") : Bson.asString(body);
        if (nodeId == null || nodeId.isEmpty())
        {
            out.error(KIND, "names no node; write \"" + KIND + "\": { \"Node\": \"Control\", \"AtLeast\": 3 }");
            return null;
        }

        String treeId = config != null ? Bson.str(config, "Tree", "") : "";
        if (treeId == null || treeId.isEmpty()) treeId = DEFAULT_TREE.get();
        if (treeId == null || treeId.isEmpty())
        {
            // Reported, and then KEPT rather than dropped — the one place this layer's "a dropped
            // requirement is wrong in the permissive direction" rule gives the wrong answer. A
            // dropped conjunct on an ability is an ability somebody reaches early; a dropped
            // prerequisite on a tree node is a node that costs its points and opens to everyone,
            // including the ranks below it. A gate naming no tree resolves to no node and fails
            // closed instead, so the node stays locked and the log says why.
            out.error(KIND, "'" + nodeId + "' has no \"Tree\" and is not authored inside one;"
                + " the node it gates will stay locked");
            treeId = "";
        }

        return new SkillNodeRequirement(treeId, nodeId, config != null ? Bson.i(config, "AtLeast", 1) : 1);
    }

    @Override
    public boolean isMet(RequirementContext ctx)
    {
        if (!ctx.isValid()) return false;

        ISkillNode node = resolve();
        if (node == null) return false; // unresolvable gate fails closed

        // Through the service rather than straight at the component: that is the one place that
        // knows a rank can also come from an oracle, from "Unlocked": true, or from a Mirror node's
        // source (an innate technique's mastery level).
        //
        // The service wants the store and the buffer apart; the context carries whichever one the
        // caller had, so it is split back here the same way every other framework entry point does.
        CommandBuffer<EntityStore> buffer = ctx.access() instanceof CommandBuffer<EntityStore> cb ? cb : null;
        Store<EntityStore> store = buffer != null ? buffer.getStore() : (Store<EntityStore>) ctx.access();

        return SkillTreeService.heldLevel(store, buffer, ctx.entity(), this.treeId, node) >= this.atLeast;
    }

    @Override
    public void collectSignals(SignalSink sink) {
        sink.watch(this.signal);
    }

    @Nullable
    private ISkillNode resolve()
    {
        SkillTreeData tree = SkillTreeData.getTree(this.treeId);
        if (tree == null) return null;

        if (!this.resolved)
        {
            for (ISkillNode candidate : tree.getNodes())
            {
                if (this.nodeId.equals(candidate.getId()) || this.nodeId.equals(candidate.getDisplayName()))
                {
                    this.nodeIndex = candidate.getNodeIndex();
                    break;
                }
            }
            this.resolved = true;
        }
        return tree.getNode(this.nodeIndex);
    }

    @Nullable
    @Override
    public String describe()
    {
        // The display name is what the player sees on the node itself, so prefer it over the id.
        ISkillNode node = resolve();
        String name = node != null && node.getDisplayName() != null ? node.getDisplayName() : this.nodeId.replace('_', ' ');
        return this.atLeast > 1 ? name + " Lvl. " + this.atLeast : name;
    }

    /** The node this gate points at, for a surface that wants to fold it into a parent's row. */
    @Nullable
    public ISkillNode target() {
        return resolve();
    }

    public String getNodeId() {
        return this.nodeId;
    }

    public int getAtLeast() {
        return this.atLeast;
    }

    @Override
    public String toString() {
        return KIND + "{" + this.treeId + '/' + this.nodeId + (this.atLeast > 1 ? " >=" + this.atLeast : "") + "}";
    }
}
