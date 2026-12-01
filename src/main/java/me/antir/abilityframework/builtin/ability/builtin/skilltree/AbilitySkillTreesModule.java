package me.antir.abilityframework.builtin.ability.builtin.skilltree;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.AbilityFrameworkPlugin;
import me.antir.abilityframework.builtin.ability.builtin.skilltree.ability.action.GiveSkillTreePoints;
import me.antir.abilityframework.builtin.ability.builtin.skilltree.ability.action.GrantSkillTree;
import me.antir.abilityframework.builtin.ability.builtin.skilltree.ability.action.RevokeSkillTree;
import me.antir.abilityframework.builtin.ability.builtin.skilltree.ability.action.UnlockSkillTreeNode;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

/**
 * Sub-plugin joining the SkillTrees module and the ability runtime: the skill-tree verbs an ability
 * file may use. Either side can run without the other.
 *
 * <ul>
 * <li>Manifest dependencies are optional: the client cannot see sub-plugins and refuses a mod that
 *     hard-depends on one.</li>
 * <li>The item-side interaction twins live in the SkillTrees module; both call {@code SkillTreeService}.</li>
 * </ul>
 */
public final class AbilitySkillTreesModule extends JavaPlugin
{
    public AbilitySkillTreesModule(JavaPluginInit init) {
        super(init);
    }

    @Override
    protected void setup()
    {
        registerActions();

        // After the skill-tree module's hook, which attaches progress and runs the first sweep;
        // running earlier would work but cost a second sweep.
        AbilityFrameworkPlugin.registerJoinHook(AbilityFrameworkPlugin.JOIN_SKILL_TREES + 1, this::onPlayerJoin);
    }

    private void registerActions()
    {
        AbilityVocabulary.registerAction("GrantSkillTree", GrantSkillTree::compile);
        AbilityVocabulary.registerAction("RevokeSkillTree", RevokeSkillTree::compile);
        AbilityVocabulary.registerAction("UnlockSkillTreeNode", UnlockSkillTreeNode::compile);
        AbilityVocabulary.registerAction("GiveSkillTreePoints", GiveSkillTreePoints::compile);
    }

    /**
     * Re-derives the tree grants the joining player's abilities declare, repairing abilities learned
     * before their {@code OnLearned} grant existed.
     */
    private void onPlayerJoin(Ref<EntityStore> ref, Store<EntityStore> store) {
        GrantSkillTree.reconcile(store, null, ref);
    }
}
