package me.antir.abilityframework.builtin.ability7.builtin.skilltree.requirement;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.AbilityProgress;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.core.progression.Requirement;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.data.SkillTreeData;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Gates in both directions between skill trees and ability7.
 *
 * <p>Into the skill tree's {@code Requirements} (the shared unlock vocabulary), so a node can wait on
 * an ability7 ability:
 * <pre>
 * { "A7Ability": { "Ability": "A7_Pull_Orb", "AtLeast": 5 } }     (learned, at level 5 or more)
 * { "A7Witnessed": { "Ability": "A7_Domain_Field", "Times": 1 } }
 * </pre>
 * The bridge re-sweeps a player's trees whenever an ability7 ability is learned or levels, so these
 * are checked when they can change; nothing polls them.
 *
 * <p>Into an ability7 {@code Unlock.Requires}, so an ability can wait on a node:
 * <pre>
 * { "SkillNode": { "Tree": "Cursed_Energy", "Node": "Control", "AtLeast": 3 } }
 * </pre>
 */
public final class A7NodeRequirements
{
    private A7NodeRequirements() {}

    public static void register()
    {
        AbilityVocabulary.registerRequirement("A7Ability", A7NodeRequirements::ability);
        AbilityVocabulary.registerRequirement("A7Witnessed", A7NodeRequirements::witnessed);
        Ability7.extensions().requirement("SkillNode", A7NodeRequirements::skillNode);
    }

    // ======================== FOR SKILL NODES ========================
    @Nullable
    private static IRequirement ability(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = config != null ? Bson.str(config, "Ability", "") : Bson.asString(body);
        if (id == null || id.isEmpty())
        {
            out.error("A7Ability", "names no ability; write { \"Ability\": \"X\", \"AtLeast\": 5 }");
            return null;
        }
        int atLeast = Math.max(1, config != null ? Bson.i(config, "AtLeast", 1) : 1);
        return new IRequirement()
        {
            @Override
            public boolean isMet(RequirementContext ctx)
            {
                if (!ctx.isValid()) return false;
                AbilitySet set = ctx.access().getComponent(ctx.entity(), Ability7.abilitySetType());
                int slot = set != null ? set.slotOf(id) : -1;
                return slot >= 0 && set.get(slot).level >= atLeast;
            }

            @Override
            public String describe() {
                return id.replace('_', ' ') + (atLeast > 1 ? " Lvl. " + atLeast : "");
            }
        };
    }

    @Nullable
    private static IRequirement witnessed(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = config != null ? Bson.str(config, "Ability", "") : Bson.asString(body);
        if (id == null || id.isEmpty())
        {
            out.error("A7Witnessed", "names no ability; write { \"Ability\": \"X\", \"Times\": 1 }");
            return null;
        }
        int times = Math.max(1, config != null ? Bson.i(config, "Times", 1) : 1);
        return new IRequirement()
        {
            @Override
            public boolean isMet(RequirementContext ctx)
            {
                if (!ctx.isValid()) return false;
                AbilityProgress p = ctx.access().getComponent(ctx.entity(), Ability7.progressType());
                return p != null && p.witnessed(id) >= times;
            }

            @Override
            public String describe() {
                return "Witnessed " + id.replace('_', ' ') + (times > 1 ? " x" + times : "");
            }
        };
    }

    // ======================== FOR ABILITY7 UNLOCKS ========================
    @Nullable
    private static Requirement skillNode(BsonValue body, Linker l)
    {
        BsonDocument config = Bson.asDoc(body);
        String tree = config != null ? Bson.str(config, "Tree", "") : "";
        String node = config != null ? Bson.str(config, "Node", "") : "";
        if (tree == null || tree.isEmpty() || node == null || node.isEmpty())
        {
            l.error("names a tree and a node: { \"Tree\": \"Cursed_Energy\", \"Node\": \"Control\", \"AtLeast\": 3 }");
            return null;
        }
        int atLeast = Math.max(1, Bson.i(config, "AtLeast", 1));
        return new Requirement()
        {
            @Override
            public boolean met(Check c)
            {
                ISkillNode target = find(tree, node);
                if (target == null) return false;
                CommandBuffer<EntityStore> buffer = c.access instanceof CommandBuffer<EntityStore> cb ? cb : null;
                Store<EntityStore> store = c.store;
                return SkillTreeService.heldLevel(store, buffer, c.ref, tree, target) >= atLeast;
            }

            @Override
            public String describe() {
                return tree + "/" + node + (atLeast > 1 ? " rank " + atLeast : "");
            }
        };
    }

    /** By id, then display name; looked up each time because trees register one at a time and reload. */
    @Nullable
    private static ISkillNode find(String treeId, String nodeId)
    {
        SkillTreeData tree = SkillTreeData.getTree(treeId);
        if (tree == null) return null;
        for (ISkillNode candidate : tree.getNodes())
        {
            if (nodeId.equals(candidate.getId()) || nodeId.equals(candidate.getDisplayName())) return candidate;
        }
        return null;
    }
}
