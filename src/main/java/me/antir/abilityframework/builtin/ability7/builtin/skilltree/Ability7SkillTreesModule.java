package me.antir.abilityframework.builtin.ability7.builtin.skilltree;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.Ability7Module;
import me.antir.abilityframework.builtin.ability7.builtin.skilltree.effect.A7NodeEffects;
import me.antir.abilityframework.builtin.ability7.builtin.skilltree.op.SkillTreeOps;
import me.antir.abilityframework.builtin.ability7.builtin.skilltree.requirement.A7NodeRequirements;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.core.progression.ProgressListener;
import me.antir.abilityframework.builtin.ability7.core.progression.Progression;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.skillTree.SkillTreesModule;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;

/**
 * Sub-plugin joining skill trees and ability7, both ways:
 *
 * <ul>
 *     <li><b>Nodes act on abilities</b>: effects {@code A7Learn}, {@code A7GrantXp}, {@code A7LevelGrant},
 *     {@code A7Modifier}; gates {@code A7Ability} and {@code A7Witnessed}; and a {@code Mirror} node may
 *     read an ability's level ({@code "Source": "Ability7", "SourceId": "A7_Pull_Orb"}).</li>
 *     <li><b>Abilities act on trees</b>: ops {@code GrantSkillTree}, {@code RevokeSkillTree},
 *     {@code UnlockSkillTreeNode}, {@code GiveSkillTreePoints} (from {@code OnLearned} / {@code OnLevelUp}),
 *     and the {@code SkillNode} requirement in an {@code Unlock}.</li>
 *     <li><b>Kept in step</b>: learning, levelling or witnessing an ability re-sweeps the player's trees,
 *     which is what makes an {@code A7Ability} gate (and a Mirror node's free ranks) take effect.</li>
 * </ul>
 *
 * Manifest dependencies are optional (the client refuses a mod that hard-depends on a sub-plugin), so
 * with either side switched off this registers nothing.
 */
public final class Ability7SkillTreesModule extends JavaPlugin
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    public static final String RANK_SOURCE = "Ability7";

    public Ability7SkillTreesModule(JavaPluginInit init) {
        super(init);
    }

    @Override
    protected void setup()
    {
        if (Ability7Module.get() == null || SkillTreesModule.get() == null)
        {
            LOGGER.atInfo().log("[ability7] skill-tree bridge idle: %s is not running", Ability7Module.get() == null ? "Ability7" : "SkillTrees");
            return;
        }
        A7NodeEffects.register();
        A7NodeRequirements.register();
        registerOps(Ability7.extensions());
        SkillTreeService.registerRankSource(RANK_SOURCE, Ability7SkillTreesModule::rank);
        Progression.listen(new Sweeper());
    }

    /** Registered before assets load, so ability files can use them. */
    private static void registerOps(AbilityExtensions ext)
    {
        ext.op("GrantSkillTree", SkillTreeOps.GrantSpec.CODEC, "Tree");
        ext.op("RevokeSkillTree", SkillTreeOps.RevokeSpec.CODEC, "Tree");
        ext.op("UnlockSkillTreeNode", SkillTreeOps.UnlockNodeSpec.CODEC, "Node");
        ext.op("GiveSkillTreePoints", SkillTreeOps.PointsSpec.CODEC, "Amount");
    }

    /** A Mirror node's rank: the ability's level, 0 when it is not learned. */
    private static int rank(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String abilityId)
    {
        ComponentAccessor<EntityStore> access = commandBuffer != null ? commandBuffer : store;
        AbilitySet set = access.getComponent(entity, Ability7.abilitySetType());
        int slot = set != null && abilityId != null ? set.slotOf(abilityId) : -1;
        return slot >= 0 ? set.get(slot).level : 0;
    }

    /** Re-sweeps the trees whenever an ability7 change could open a node. Re-entry is the service's to stop. */
    private static final class Sweeper implements ProgressListener
    {
        @Override
        public void learned(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, int level) {
            sweep(store, access, ref);
        }

        @Override
        public void levelUp(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, int from, int to) {
            sweep(store, access, ref);
        }

        @Override
        public void witnessed(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, int total) {
            sweep(store, access, ref);
        }

        private static void sweep(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
        {
            ComponentType<EntityStore, SkillTreeComponent> type = SkillTreesModule.getSkillTreeComponentType();
            if (type == null || access.getComponent(ref, type) == null) return;
            SkillTreeService.sweep(store, access instanceof CommandBuffer<EntityStore> cb ? cb : null, ref);
        }
    }
}
