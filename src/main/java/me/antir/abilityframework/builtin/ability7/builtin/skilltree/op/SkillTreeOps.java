package me.antir.abilityframework.builtin.ability7.builtin.skilltree.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.op.OpSpec;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * The skill-tree verbs an ability7 hook may use, typically from {@code Progression.OnLearned} or
 * {@code OnLevelUp} ("learning Swordsmanship opens the Sword tree", "level 5 pays a point"). The
 * same {@link SkillTreeService} calls as the item interactions and gen-4's actions.
 *
 * <pre>
 * { "GrantSkillTree": "Sword" }                     or { "Tree": "Sword", "Trees": [...], "Points": 1, "Pool": "Skill", "To": "Self" }
 * { "RevokeSkillTree": "Sword" }
 * { "UnlockSkillTreeNode": { "Tree": "Sword", "Node": "Riposte", "Level": 1, "Purchase": false, "GrantTree": true } }
 * { "GiveSkillTreePoints": 1 }                      or { "Amount": 2, "Pool": "Innate" | "Tree": "Innate_Limitless" }
 * </pre>
 */
public final class SkillTreeOps
{
    private SkillTreeOps() {}

    private static boolean targets(@Nullable String to, Linker l)
    {
        if (to == null || to.equals("Self")) return false;
        if (to.equals("Targets")) return true;
        l.error("To must be Self or Targets");
        return false;
    }

    private interface Grant
    {
        void apply(EffectContext ctx, @Nullable CommandBuffer<EntityStore> buffer, Ref<EntityStore> ref);
    }

    private static Op each(boolean targets, Grant grant)
    {
        return ctx ->
        {
            CommandBuffer<EntityStore> buffer = ctx.access instanceof CommandBuffer<EntityStore> cb ? cb : null;
            if (!targets)
            {
                if (ctx.self != null && ctx.self.isValid()) grant.apply(ctx, buffer, ctx.self);
                return true;
            }
            for (int i = 0; i < ctx.targetCount(); i++)
            {
                ctx.target = ctx.targetAt(i);
                grant.apply(ctx, buffer, ctx.target);
            }
            ctx.target = null;
            return true;
        };
    }

    private static String[] trees(@Nullable String tree, @Nullable String[] more, Linker l)
    {
        List<String> ids = new ArrayList<>();
        if (tree != null && !tree.isEmpty()) ids.add(tree);
        if (more != null) for (String t : more) if (t != null && !t.isEmpty()) ids.add(t);
        // Not checked against the loaded trees: an ability may compile before the tree store loads.
        if (ids.isEmpty()) l.error("names the skill tree: the FILENAME, which is case-sensitive");
        return ids.toArray(String[]::new);
    }

    // ======================== GrantSkillTree ========================
    public static final class GrantSpec implements OpSpec
    {
        public static final BuilderCodec<GrantSpec> CODEC = BuilderCodec.builder(GrantSpec.class, GrantSpec::new)
            .append(new KeyedCodec<>("Tree", Codec.STRING), (s, v) -> s.tree = v, s -> s.tree).add()
            .append(new KeyedCodec<>("Trees", Codec.STRING_ARRAY), (s, v) -> s.trees = v, s -> s.trees).add()
            .append(new KeyedCodec<>("Points", Codec.INTEGER), (s, v) -> s.points = v, s -> s.points).add()
            .append(new KeyedCodec<>("Pool", Codec.STRING), (s, v) -> s.pool = v, s -> s.pool).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String tree, pool, to;
        String[] trees;
        Integer points;

        @Override
        public Op link(Linker l)
        {
            String[] ids = trees(tree, trees, l);
            int pts = points != null ? Math.max(0, points) : 0;
            String p = pool != null ? pool : "";
            return each(targets(to, l), (ctx, buffer, ref) ->
            {
                for (String id : ids) SkillTreeService.grantTree(ctx.store, buffer, ref, id);
                if (pts > 0) SkillTreeService.givePoints(ctx.store, buffer, ref, p, pts);
            });
        }
    }

    // ======================== RevokeSkillTree ========================
    public static final class RevokeSpec implements OpSpec
    {
        public static final BuilderCodec<RevokeSpec> CODEC = BuilderCodec.builder(RevokeSpec.class, RevokeSpec::new)
            .append(new KeyedCodec<>("Tree", Codec.STRING), (s, v) -> s.tree = v, s -> s.tree).add()
            .append(new KeyedCodec<>("Trees", Codec.STRING_ARRAY), (s, v) -> s.trees = v, s -> s.trees).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String tree, to;
        String[] trees;

        @Override
        public Op link(Linker l)
        {
            String[] ids = trees(tree, trees, l);
            return each(targets(to, l), (ctx, buffer, ref) ->
            {
                for (String id : ids) SkillTreeService.revokeTree(ctx.store, buffer, ref, id);
            });
        }
    }

    // ======================== UnlockSkillTreeNode ========================
    public static final class UnlockNodeSpec implements OpSpec
    {
        public static final BuilderCodec<UnlockNodeSpec> CODEC = BuilderCodec.builder(UnlockNodeSpec.class, UnlockNodeSpec::new)
            .append(new KeyedCodec<>("Tree", Codec.STRING), (s, v) -> s.tree = v, s -> s.tree).add()
            .append(new KeyedCodec<>("Node", Codec.STRING), (s, v) -> s.node = v, s -> s.node).add()
            .append(new KeyedCodec<>("Nodes", Codec.STRING_ARRAY), (s, v) -> s.nodes = v, s -> s.nodes).add()
            .append(new KeyedCodec<>("Level", Formula.CODEC), (s, v) -> s.level = v, s -> s.level).add()
            .append(new KeyedCodec<>("Purchase", Codec.BOOLEAN), (s, v) -> s.purchase = v, s -> s.purchase)
            .documentation("Buy the next rank at its price instead of unlocking it free; ignores Level.").add()
            .append(new KeyedCodec<>("GrantTree", Codec.BOOLEAN), (s, v) -> s.grantTree = v, s -> s.grantTree)
            .documentation("Grant the tree first (default true).").add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String tree, node, to;
        String[] nodes;
        Formula level;
        Boolean purchase, grantTree;

        @Override
        public Op link(Linker l)
        {
            if (tree == null || tree.isEmpty()) l.error("names the skill tree the nodes belong to");
            List<String> names = new ArrayList<>();
            if (node != null && !node.isEmpty()) names.add(node);
            if (nodes != null) for (String n : nodes) if (n != null && !n.isEmpty()) names.add(n);
            if (names.isEmpty()) l.error("names at least one node (\"Node\" / \"Nodes\", by Id)");
            Expr rank = l.expr(level, Expr.ONE);
            boolean buy = purchase != null && purchase;
            boolean grant = grantTree == null || grantTree;
            String t = tree;
            return each(targets(to, l), (ctx, buffer, ref) ->
            {
                if (t == null) return;
                if (grant) SkillTreeService.grantTree(ctx.store, buffer, ref, t);
                int r = Math.max(1, Math.round(rank.eval(ctx)));
                for (String name : names)
                {
                    int index = SkillTreeService.nodeIndexOf(t, name);
                    if (index < 0) continue;
                    if (buy) SkillTreeService.purchase(ctx.store, buffer, ref, t, index);
                    else SkillTreeService.unlock(ctx.store, buffer, ref, t, index, r);
                }
            });
        }
    }

    // ======================== GiveSkillTreePoints ========================
    public static final class PointsSpec implements OpSpec
    {
        public static final BuilderCodec<PointsSpec> CODEC = BuilderCodec.builder(PointsSpec.class, PointsSpec::new)
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .append(new KeyedCodec<>("Pool", Codec.STRING), (s, v) -> s.pool = v, s -> s.pool).add()
            .append(new KeyedCodec<>("Tree", Codec.STRING), (s, v) -> s.tree = v, s -> s.tree)
            .documentation("Derive the pool from a tree id instead of naming it. Ignored when Pool is set.").add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        Formula amount;
        String pool, tree, to;

        @Override
        public Op link(Linker l)
        {
            Expr n = l.expr(amount, Expr.ONE);
            String p = pool != null && !pool.isEmpty() ? pool : SkillTreeComponent.poolFor(tree != null ? tree : "");
            return each(targets(to, l), (ctx, buffer, ref) ->
            {
                int pts = Math.round(n.eval(ctx));
                if (pts > 0) SkillTreeService.givePoints(ctx.store, buffer, ref, p, pts);
            });
        }
    }
}
