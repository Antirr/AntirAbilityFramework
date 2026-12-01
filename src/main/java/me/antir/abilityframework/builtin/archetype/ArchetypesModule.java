package me.antir.abilityframework.builtin.archetype;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;
import com.hypixel.hytale.server.core.command.system.CommandRegistry;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.AbilityFrameworkPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import me.antir.abilityframework.builtin.archetype.commands.ArchetypeCommands;
import me.antir.abilityframework.builtin.archetype.component.ArchetypeComponent;
import me.antir.abilityframework.builtin.archetype.data.IArchetype;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeReapplySystem;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeSlotSystem;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeMembershipSystem;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeXpSystem;

import javax.annotation.Nullable;

public final class ArchetypesModule extends JavaPlugin
{
    private static ArchetypesModule instance;
    private static AssetStore<String, IArchetype, IndexedLookupTableAssetMap<String, IArchetype>> ASSET_STORE;

    private static ComponentType<EntityStore, ArchetypeComponent> archetypeComponentType;

    public ArchetypesModule(JavaPluginInit init)
    {
        super(init);
        instance = this;
    }

    public void onPlayerJoin(Ref<EntityStore> ref, Store<EntityStore> store)
    {
        // Every player carries an archetype component (the ability/attribute archetype layer reads it).
        store.ensureAndGetComponent(ref, ArchetypeComponent.getComponentType());
    }

    public static ArchetypesModule get() {
        return instance;
    }

    @Override
    protected void setup()
    {
        registerAssets();
        registerCommands(getCommandRegistry());
        registerEntityRegistry(getEntityStoreRegistry());
        AbilityFrameworkPlugin.registerJoinHook(AbilityFrameworkPlugin.JOIN_ARCHETYPES, this::onPlayerJoin);
    }

    public void registerAssets()
    {
        ASSET_STORE = AssetRegistry.register(HytaleAssetStore.builder(IArchetype.class, new IndexedLookupTableAssetMap<>(IArchetype[]::new))
                        .setPath("Ability/Archetypes")
                        .setCodec(IArchetype.CODEC)
                        .setKeyFunction(IArchetype::getId)
                        .setReplaceOnRemove(IArchetype::getUnknownFor)
                        .setExtension(".json")
                        .build()
        );
    }

    public void registerCommands(CommandRegistry commandRegistry)
    {
        commandRegistry.registerCommand(new ArchetypeCommands());
    }

    public void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        /** Components */
        archetypeComponentType = entityRegistry.registerComponent(ArchetypeComponent.class, "Archetype", ArchetypeComponent.CODEC);

        /** Systems */
        // Applies slot swaps for every ArchetypeSlot a game module registers — see ArchetypeSlots.
        entityRegistry.registerSystem(new ArchetypeSlotSystem());
        // Re-applies a slot's effects in place, for callers with no CommandBuffer of their own.
        entityRegistry.registerSystem(new ArchetypeReapplySystem());
        // Grants/revokes a single archetype additively, for callers with no CommandBuffer of their own.
        entityRegistry.registerSystem(new ArchetypeMembershipSystem());
        // Awards mastery XP, for callers with no CommandBuffer of their own.
        entityRegistry.registerSystem(new ArchetypeXpSystem());
    }

    /** AssetMap */
    public static AssetStore<String, IArchetype, IndexedLookupTableAssetMap<String, IArchetype>> getAssetStore()
    {
        if (ASSET_STORE == null) ASSET_STORE = AssetRegistry.getAssetStore(IArchetype.class);
        return ASSET_STORE;
    }

    @Nullable
    @SuppressWarnings("unchecked")
    public static IndexedLookupTableAssetMap<String, IArchetype> getAssetMap()
    {
        AssetStore<String, IArchetype, IndexedLookupTableAssetMap<String, IArchetype>> store = getAssetStore();
        return store != null ? (IndexedLookupTableAssetMap<String, IArchetype>) store.getAssetMap() : null;
    }

    public static ComponentType<EntityStore, ArchetypeComponent> getArchetypeComponentType() {
        return archetypeComponentType;
    }
}
