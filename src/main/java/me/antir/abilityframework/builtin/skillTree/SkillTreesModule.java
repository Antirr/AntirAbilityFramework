package me.antir.abilityframework.builtin.skillTree;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.event.LoadedAssetsEvent;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.registry.CodecMapRegistry;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.AbilityFrameworkPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityModAsset;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;
import me.antir.abilityframework.builtin.skillTree.data.SkillTreeData;
import me.antir.abilityframework.builtin.skillTree.data.effect.AbilityUnlockEffect;
import me.antir.abilityframework.builtin.skillTree.data.effect.AttributeModifierEffect;
import me.antir.abilityframework.builtin.skillTree.data.effect.GrantItemEffect;
import me.antir.abilityframework.builtin.skillTree.data.effect.GrantTitleEffect;
import me.antir.abilityframework.builtin.skillTree.data.effect.PointGrantEffect;
import me.antir.abilityframework.builtin.skillTree.data.effect.ISkillNodeEffect;
import me.antir.abilityframework.builtin.skillTree.data.effect.LevelGrantEffect;
import me.antir.abilityframework.builtin.skillTree.data.effect.ModifierUnlockEffect;
import me.antir.abilityframework.builtin.skillTree.data.effect.UpgradeEffect;
import me.antir.abilityframework.builtin.skillTree.data.effect.XpGrantEffect;
import me.antir.abilityframework.builtin.skillTree.interactions.GiveSkillTreePointsInteraction;
import me.antir.abilityframework.builtin.skillTree.interactions.GrantSkillTreeInteraction;
import me.antir.abilityframework.builtin.skillTree.interactions.RevokeSkillTreeInteraction;
import me.antir.abilityframework.builtin.skillTree.interactions.UnlockSkillTreeNodeInteraction;
import me.antir.abilityframework.builtin.skillTree.requirement.SkillNodeRequirement;
import me.antir.abilityframework.builtin.skillTree.systems.AbilityLevelUpSkillTreeListener;
import me.antir.abilityframework.builtin.skillTree.systems.SkillNodeRequirementsMetHandler;
import me.antir.abilityframework.builtin.skillTree.systems.SkillNodeUnlockedHandler;
import me.antir.abilityframework.builtin.skillTree.systems.SkillTreeAbilityChangedHandler;
import me.antir.abilityframework.builtin.skillTree.systems.SkillTreeRequirementSweepSystem;

/**
 * Skill trees: the {@code Server/SkillTrees} asset store, the per-player purchase record, the
 * effect vocabulary a node can grant, and the systems that apply purchases and keep tree state in
 * step with ability progress.
 *
 * <p>Registered AFTER {@link AbilityModule} in the plugin's module list, which is a real ordering
 * requirement rather than a stylistic one: the unlock vocabulary a node gates on is registered
 * there, and trees load after the ability and mod stores so a node's ids have something to name.
 * The manifest states that as {@code OptionalDependencies} and
 * not {@code Dependencies}: the engine decodes a sub-plugin's {@code Dependencies} into an
 * unmodifiable map and then {@code PluginManifest.inherit} puts the parent into it, so any
 * sub-plugin declaring {@code Dependencies} kills the server at boot. Both keys add the same
 * ordering edge in {@code Mod}'s graph, and the ability module ships in this jar so it is never
 * actually absent.
 *
 * <p>Trees sit on top of abilities but nothing in abilities reaches back into trees — the dependency
 * runs one way, which is what makes this its own module rather than another wing of that one.
 */
public class SkillTreesModule extends JavaPlugin
{
    private static SkillTreesModule instance;

    private static ComponentType<EntityStore, SkillTreeComponent> skillTreeComponentType;

    public SkillTreesModule(JavaPluginInit init)
    {
        super(init);
        instance = this;
    }

    public static SkillTreesModule get() {
        return instance;
    }

    @Override
    protected void setup()
    {
        registerAssets();
        registerEntityRegistry(getEntityStoreRegistry());
        registerEvents(getEventRegistry());
        registerCodecs();
        registerInteractions(getCodecRegistry(Interaction.CODEC));
        AbilityFrameworkPlugin.registerJoinHook(AbilityFrameworkPlugin.JOIN_SKILL_TREES, this::onPlayerJoin);
    }

    public void registerAssets()
    {
        // Node effects reference abilities and talents by id, so trees load after both stores (a
        // node's AbilityUnlock/ModifierUnlock is resolved when the node fires, but the tree
        // registration pass wants the ids present for validation).
        AssetRegistry.register(HytaleAssetStore.builder(SkillTreeData.class, new DefaultAssetMap<String, SkillTreeData>())
                .setPath("SkillTrees")
                .setCodec(SkillTreeData.CODEC)
                .setKeyFunction(SkillTreeData::getId)
                .loadsAfter(AbilityAsset.class)
                .loadsAfter(AbilityModAsset.class)
                .build());
    }

    public void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        // Id kept verbatim from when this lived in ArcaneContent — it is the save key, so
        // renaming it here would orphan every existing player's purchased nodes.
        skillTreeComponentType = entityRegistry.registerComponent(SkillTreeComponent.class, "SkillTreeComponent", SkillTreeComponent.CODEC);

        // Node-unlock effect dispatch, and the two listeners that keep tree state in sync with
        // ability progress.
        entityRegistry.registerSystem(new SkillNodeUnlockedHandler());
        entityRegistry.registerSystem(new SkillTreeAbilityChangedHandler());
        entityRegistry.registerSystem(new AbilityLevelUpSkillTreeListener());
        entityRegistry.registerSystem(new SkillTreeRequirementSweepSystem());
        entityRegistry.registerSystem(new SkillNodeRequirementsMetHandler());
    }

    /**
     * Ensures the progress component and runs one sweep per join.
     *
     * <p>The sweep is what grants FREE nodes, and it only runs on the events that can change a
     * requirement's inputs — an attribute change, an ability level-up, a purchase. A player who
     * joins and does none of those never gets the free roots of their trees, which is exactly the
     * state a fresh character is in. One sweep here closes that hole; it is idempotent, so it costs
     * a walk of the granted trees and nothing else on every subsequent join.
     */
    public void onPlayerJoin(Ref<EntityStore> ref, Store<EntityStore> store)
    {
        store.ensureAndGetComponent(ref, skillTreeComponentType);
        SkillTreeService.sweep(store, null, ref);
    }

    public void registerEvents(EventRegistry eventRegistry)
    {
        eventRegistry.register(LoadedAssetsEvent.class, SkillTreeData.class, this::onSkillTreesLoaded);
    }

    public void registerCodecs()
    {
        // The tree-local gate: "this node needs that node at rank N". Registered here rather than
        // with the ability requirements because it reads the skill-tree purchase record, which is
        // this module's component — and into the UNLOCK vocabulary, so an ability's own Unlock block
        // can name a node exactly as a node can.
        SkillNodeRequirement.register();

        // Node effects that need nothing beyond the framework. Game-specific ones (a stat bonus over
        // the game's own stat table, a trait grant) register their own types into this registry.
        ISkillNodeEffect.CODEC
                .register("AbilityUnlock", AbilityUnlockEffect.class, AbilityUnlockEffect.CODEC)
                .register(ModifierUnlockEffect.TYPE, ModifierUnlockEffect.class, ModifierUnlockEffect.CODEC)
                // The same effect under the name a host project's gen-4 twin used to carry, so the
                // trees written against that twin keep working now that there is only one of them.
                .register(ModifierUnlockEffect.ALIAS, ModifierUnlockEffect.class, ModifierUnlockEffect.CODEC)
                .register("XpGrant", XpGrantEffect.class, XpGrantEffect.CODEC)
                .register("LevelGrant", LevelGrantEffect.class, LevelGrantEffect.CODEC)
                .register("AttributeModifier", AttributeModifierEffect.class, AttributeModifierEffect.CODEC)
                .register("GrantItem", GrantItemEffect.class, GrantItemEffect.CODEC)
                // Titles ship in this jar, so the type is always decodable; an id that names no
                // deployed title no-ops rather than failing the tree's load.
                .register("GrantTitle", GrantTitleEffect.class, GrantTitleEffect.CODEC)
                .register("PointGrant", PointGrantEffect.class, PointGrantEffect.CODEC)
                .register("Upgrade", UpgradeEffect.class, UpgradeEffect.CODEC);
    }

    /**
     * The item-side vocabulary: four spellings an item's {@code Interactions} block may name.
     *
     * <p>Every one of them has an ability-verb twin in the {@code AbilitySkillTrees} sub-plugin, and
     * the pair is deliberate rather than duplication. A tree, a node or a point arrives EITHER because
     * something was learned or levelled — the ability layer's moment, reached from an
     * {@code OnLearned} or {@code OnLevelUp} block — or because an object was used, which is not a
     * moment the ability layer has any view of. A manual that teaches a discipline has no ability to
     * hang a hook off, and inventing one so the grant has somewhere to live would put a phantom entry
     * in the reader's library.
     *
     * <p>Both surfaces call the same {@link SkillTreeService} methods, so the two can disagree about
     * a pool, a rank price or what "already had it" means only if that one class does.
     *
     * <p>Registered HERE rather than by the ability module for the reason every other registration in
     * this class is: the interactions read the skill-tree component, which is this module's, and a
     * server running trees with the ability plugin switched off still gets them.
     */
    public void registerInteractions(CodecMapRegistry.Assets<Interaction, ?> interactionRegistry)
    {
        interactionRegistry.register("GrantSkillTree", GrantSkillTreeInteraction.class, GrantSkillTreeInteraction.CODEC);
        interactionRegistry.register("RevokeSkillTree", RevokeSkillTreeInteraction.class, RevokeSkillTreeInteraction.CODEC);
        interactionRegistry.register("UnlockSkillTreeNode", UnlockSkillTreeNodeInteraction.class, UnlockSkillTreeNodeInteraction.CODEC);
        interactionRegistry.register("GiveSkillTreePoints", GiveSkillTreePointsInteraction.class, GiveSkillTreePointsInteraction.CODEC);
    }

    /** Component Types */
    public static ComponentType<EntityStore, SkillTreeComponent> getSkillTreeComponentType() {
        return skillTreeComponentType;
    }

    private void onSkillTreesLoaded(LoadedAssetsEvent<String, SkillTreeData, DefaultAssetMap<String, SkillTreeData>> event)
    {
        // register() computes node positions and edge pairs, so it must run on every (re)load.
        SkillTreeData.getAssetMap().getAssetMap().values().forEach(SkillTreeData::register);
    }
}
