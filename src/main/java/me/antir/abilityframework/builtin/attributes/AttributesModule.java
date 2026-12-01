package me.antir.abilityframework.builtin.attributes;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;
import com.hypixel.hytale.server.core.command.system.CommandRegistry;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.registry.CodecMapRegistry;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.AbilityFrameworkPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.attributes.commands.AttributeCommands;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.DoubleAttributeValue;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;
import me.antir.abilityframework.builtin.attributes.data.FloatAttributeValue;
import me.antir.abilityframework.builtin.attributes.data.clamp.IAttributeBound;
import me.antir.abilityframework.builtin.attributes.data.clamp.NoBound;
import me.antir.abilityframework.builtin.attributes.data.clamp.RangeBound;
import me.antir.abilityframework.builtin.attributes.data.output.AttributeTypeOutput;
import me.antir.abilityframework.builtin.attributes.data.output.DamageContributionOutput;
import me.antir.abilityframework.builtin.attributes.data.output.EntityStatOutput;
import me.antir.abilityframework.builtin.attributes.data.output.ExpressionAttributeOutput;
import me.antir.abilityframework.builtin.attributes.data.output.MovementOutput;
import me.antir.abilityframework.builtin.attributes.data.output.IAttributeOutput;
import me.antir.abilityframework.builtin.attributes.bench.AttributeBenchDriver;
import me.antir.abilityframework.builtin.attributes.bench.AttributeBenchState;
import me.antir.abilityframework.builtin.attributes.bench.AttributeBenchSweepSystem;
import me.antir.abilityframework.builtin.attributes.bench.AttributeBenchTag;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.interactions.ModifyAttributeInteraction;
import me.antir.abilityframework.builtin.attributes.systems.AttributeChangeSystem;
import me.antir.abilityframework.builtin.attributes.systems.AttributeClearSystem;
import me.antir.abilityframework.builtin.attributes.systems.AttributeDeathSystem;
import me.antir.abilityframework.builtin.attributes.systems.AttributeRespawnSystem;
import me.antir.abilityframework.builtin.attributes.data.titles.AttributeModifierEffect;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;
import me.antir.abilityframework.builtin.itemExtension.data.EnchantmentData;
import me.antir.abilityframework.builtin.itemExtension.systems.ItemDisplaySystem;
import me.antir.abilityframework.builtin.titles.data.effect.ITitleEffect;

public final class AttributesModule extends JavaPlugin
{
    private static AttributesModule instance;

    private static AssetStore<String, AbilityAsset, IndexedLookupTableAssetMap<String, AbilityAsset>> attributeStore;

    private static ComponentType<EntityStore, EntityAttributeMap> entityAttributeMapComponentType;
    private static ComponentType<EntityStore, AttributeBenchTag> attributeBenchTagType;
    private static ResourceType<EntityStore, AttributeBenchState> attributeBenchStateType;

    public AttributesModule(JavaPluginInit init)
    {
        super(init);
        instance = this;
    }

    public static AttributesModule get() {
        return instance;
    }

    @Override
    protected void setup()
    {
        registerAssets();
        registerCommands(getCommandRegistry());
        registerEntityRegistry(getEntityStoreRegistry());
        registerCodecs();
        registerInteractions(getCodecRegistry(Interaction.CODEC));
        AbilityFrameworkPlugin.registerJoinHook(AbilityFrameworkPlugin.JOIN_ATTRIBUTES, this::onPlayerJoin);
    }

    public void registerAssets()
    {
        AssetRegistry.register(HytaleAssetStore.builder(EntityAttributeType.class, new IndexedLookupTableAssetMap<>(EntityAttributeType[]::new))
                        .setPath("Entity/Attributes")
                        .setCodec(EntityAttributeType.CODEC)
                        .setKeyFunction(EntityAttributeType::getId)
                        .setReplaceOnRemove(EntityAttributeType::getUnknownFor)
                        .setExtension(".json")
                        .build()
        );
    }

    public void registerCommands(CommandRegistry commandRegistry)
    {
        commandRegistry.registerCommand(new AttributeCommands());
    }

    public void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        /** Components */
        entityAttributeMapComponentType = entityRegistry.registerComponent(EntityAttributeMap.class, "AttributeMap", EntityAttributeMap.CODEC);
        attributeBenchTagType = entityRegistry.registerComponent(AttributeBenchTag.class, AttributeBenchTag::new);
        attributeBenchStateType = entityRegistry.registerResource(AttributeBenchState.class, AttributeBenchState::new);

        /** Systems */
        // --- Core change pipeline systems ---
        // AttributeChangeSystem dispatches AttributeChangedEvent from per-tick pending changes
        // (decoupled from AttributeService); AttributeClearSystem clears the network-update queue
        // each tick (ordered AFTER the change system). Veto dispatchers are registered by
        // consumers, like AttributeChangedDispatcher.
        entityRegistry.registerSystem(new AttributeChangeSystem());
        entityRegistry.registerSystem(new AttributeClearSystem());
        // Death/respawn pair. On death, drop the temporary modifier layer (PersistenceType.CLEAR)
        // while leaving KEEP grants — traits, titles, archetypes, equipment, output-derived
        // modifiers — in place, so no content plugin needs a re-apply pass on respawn. On respawn,
        // restore values to the full formula and replay outputs.
        entityRegistry.registerSystem(new AttributeDeathSystem());
        entityRegistry.registerSystem(new AttributeRespawnSystem());

        // Auto-stamp ItemDisplayMetadata (folded IItemExtension transforms) onto extended items
        // whenever a player's inventory changes, so tooltips show extension data with no per-give wiring.
        entityRegistry.registerSystem(new ItemDisplaySystem());

        // --- Bench infrastructure (/attribute bench real) ---
        entityRegistry.registerWorldEventType(AttributeBenchDriver.CleanupEvent.class);
        entityRegistry.registerSystem(new AttributeBenchSweepSystem());
        entityRegistry.registerSystem(new AttributeBenchDriver());
        entityRegistry.registerSystem(new AttributeBenchDriver.CleanupSystem());
    }

    public void onPlayerJoin(Ref<EntityStore> ref, Store<EntityStore> store)
    {
        EntityAttributeMap map = store.ensureAndGetComponent(ref, EntityAttributeMap.getComponentType());
        // Materialize a value slot (default + bound) for every loaded attribute type. update()
        // otherwise only runs from the CODEC setter on deserialization — a FRESH player has no
        // persisted "Attributes" document, so without this the map stays empty (no Toughness=1
        // etc.) until something explicitly writes an attribute.
        map.update();
        // Output-installed modifiers (Toughness -> Damage etc.) are session state: replay every
        // attribute's outputs from its loaded value, or derived attributes sit at base until the
        // source next changes.
        AttributeService.reseedOutputs(ref, store);
    }

    public void registerCodecs()
    {
        // Register extension types so ItemExtensions.get/with can resolve them by Class (the
        // KeyedCodec overloads work without this). Multi-valued extensions register the array type.
        ItemExtensions.register(EnchantmentData[].class, EnchantmentData.KEYED_CODEC);

        // --- Bound implementations ---
        IAttributeBound.CODEC
                .register("None",  NoBound.class,   NoBound.CODEC)
                .register("Range", RangeBound.class, RangeBound.CODEC);

        // --- Effect implementations ---
        IAttributeOutput.CODEC
                .register("Attribute",  AttributeTypeOutput.class,      AttributeTypeOutput.CODEC)
                .register("Stat",       EntityStatOutput.class,         EntityStatOutput.CODEC)
                .register("Expression", ExpressionAttributeOutput.class, ExpressionAttributeOutput.CODEC)
                // Into the shared DamageProfile rather than onto another attribute: this one says
                // what a channel's strength is MADE of, which is a different claim from what it is
                // worth, and the two are usually authored side by side on the same asset.
                .register("Damage",     DamageContributionOutput.class,  DamageContributionOutput.CODEC)
                // Into the framework's shared movement table rather than onto anything of this
                // module's own — which is what lets an attribute and an ability bend the same
                // setting without either having to know the other exists.
                .register("Movement",   MovementOutput.class,            MovementOutput.CODEC);

        // --- Attribute value storage kinds ---
        EntityAttributeValue.CODEC
                .register("Float",  FloatAttributeValue.class,  FloatAttributeValue.CODEC)
                .register("Double", DoubleAttributeValue.class, DoubleAttributeValue.CODEC);

        ITitleEffect.CODEC
                .register("AttributeModifier", AttributeModifierEffect.class, AttributeModifierEffect.CODEC);
    }

    public void registerInteractions(CodecMapRegistry.Assets<Interaction,?> interactionRegistry)
    {
        interactionRegistry.register("ModifyAttribute", ModifyAttributeInteraction.class, ModifyAttributeInteraction.CODEC);
    }

    public static ComponentType<EntityStore, EntityAttributeMap> getEntityAttributeMapComponentType() {
        return entityAttributeMapComponentType;
    }

    public static ComponentType<EntityStore, AttributeBenchTag> getAttributeBenchTagType() {
        return attributeBenchTagType;
    }

    public static ResourceType<EntityStore, AttributeBenchState> getAttributeBenchStateType() {
        return attributeBenchStateType;
    }
}
