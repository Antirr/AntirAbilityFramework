package me.antir.abilityframework.builtin.ability.builtin.skilltree.ability.action;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Unlocks one or more nodes of a skill tree.
 *
 * <pre>
 * { "UnlockSkillTreeNode": { "Tree": "Sword", "Node": "Riposte" } }
 * { "UnlockSkillTreeNode": { "Tree": "Sword", "Nodes": [ "Riposte", "Lunge" ] } }
 * { "UnlockSkillTreeNode": { "Tree": "Sword", "Node": "Riposte", "Level": "1 + Level" } }
 * { "UnlockSkillTreeNode": { "Tree": "Sword", "Indices": [ 3, 7 ], "Purchase": true } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Node"}/{@code "Nodes"}: node {@code Id}s (preferred); {@code "Index"}/{@code "Indices"}:
 *     positions. Resolved at cast, since the tree may load after the ability.</li>
 * <li>Default is {@link SkillTreeService#unlock} (free, ungated). {@code "Purchase": true} uses
 *     {@link SkillTreeService#purchase}: next rank at its price, ignoring {@code "Level"}.</li>
 * <li>{@code "Level"}: a {@link Value} rank, default 1.</li>
 * <li>{@code "GrantTree"} (default true): grant the tree first.</li>
 * </ul>
 */
public final class UnlockSkillTreeNode implements IAction
{
    private final String tree;
    private final String[] nodes;
    private final int[] indices;

    /** Null means rank 1. */
    @Nullable
    private final Value level;

    private final boolean purchase;
    private final boolean grantTree;
    private final Subject subject;

    public UnlockSkillTreeNode(String tree, String[] nodes, int[] indices, @Nullable Value level,
                               boolean purchase, boolean grantTree, Subject subject)
    {
        this.tree = tree;
        this.nodes = nodes;
        this.indices = indices;
        this.level = level;
        this.purchase = purchase;
        this.grantTree = grantTree;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);

        String tree = Bson.str(config, "Tree", "");
        if (tree == null || tree.isEmpty())
        {
            out.error("Tree", "names the skill tree the nodes belong to");
            return;
        }

        List<String> names = new ArrayList<>();
        String single = Bson.str(config, "Node", "");
        if (single != null && !single.isEmpty()) names.add(single);
        for (String id : Bson.strings(config, "Nodes")) if (id != null && !id.isEmpty()) names.add(id);

        List<Integer> positions = new ArrayList<>();
        if (Bson.has(config, "Index")) positions.add(Bson.i(config, "Index", -1));
        for (BsonValue at : Bson.list(config, "Indices")) positions.add(Math.round(Bson.asFloat(at, -1.0f)));

        if (names.isEmpty() && positions.isEmpty())
        {
            out.error("Node", "names at least one node to unlock, by Id (\"Node\"/\"Nodes\") or by"
                + " position (\"Index\"/\"Indices\")");
            return;
        }

        int[] indices = new int[positions.size()];
        for (int i = 0; i < indices.length; i++) indices[i] = positions.get(i);

        out.emit(new UnlockSkillTreeNode(tree, names.toArray(new String[0]), indices,
            Bson.has(config, "Level") ? out.value(Bson.get(config, "Level"), "UnlockSkillTreeNode.Level", 1.0f) : null,
            Bson.bool(config, "Purchase", false),
            Bson.bool(config, "GrantTree", true),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();
        Store<EntityStore> store = commandBuffer != null ? commandBuffer.getStore() : target.getStore();
        if (store == null) return;

        // Before the nodes: a purchase prices against the tree's pool, and an ungranted tree is invisible.
        if (this.grantTree) SkillTreeService.grantTree(store, commandBuffer, target, this.tree);

        int rank = this.level != null ? Math.max(1, Math.round(this.level.get(ctx))) : 1;

        for (String name : this.nodes) apply(ctx, store, commandBuffer, target,
            SkillTreeService.nodeIndexOf(this.tree, name), rank);
        for (int at : this.indices) apply(ctx, store, commandBuffer, target, at, rank);
    }

    private void apply(AbilityContext ctx, Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                       Ref<EntityStore> target, int nodeIndex, int rank)
    {
        if (nodeIndex < 0) return;

        boolean changed = this.purchase
            ? SkillTreeService.purchase(store, commandBuffer, target, this.tree, nodeIndex)
            : SkillTreeService.unlock(store, commandBuffer, target, this.tree, nodeIndex, rank) > 0;

        if (changed) ctx.worked = true;
    }
}
