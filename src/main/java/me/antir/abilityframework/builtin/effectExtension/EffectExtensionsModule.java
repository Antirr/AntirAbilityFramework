package me.antir.abilityframework.builtin.effectExtension;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import me.antir.abilityframework.builtin.effectExtension.components.EffectStacksComponent;
import me.antir.abilityframework.builtin.effectExtension.data.EffectExtensionAsset;
import me.antir.abilityframework.builtin.effectExtension.data.EffectExtensionOverride;
import me.antir.abilityframework.builtin.effectExtension.data.EffectExtensions;
import me.antir.abilityframework.builtin.effectExtension.data.StackingExtension;
import me.antir.abilityframework.builtin.effectExtension.systems.EffectStackDecaySystem;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensionStore;

/**
 * Gives {@code EntityEffect} definitions the extension seam the engine doesn't provide.
 *
 * <p>The engine's effect codec is a closed key list — no metadata map, no components array, no
 * polymorphic payload — and its runtime {@code ActiveEntityEffect} is equally closed (no stack count,
 * no per-application state, one instance per effect id per entity). So a plugin that needs to say
 * anything extra about an effect has nowhere to put it. This module adds two places, both decoded by
 * the same registry:
 *
 * <ul>
 *   <li><b>Inline</b> — an {@code "Extensions"} block inside an effect's own JSON, via a second store
 *       riding the engine's {@code Entity/Effects} folder. For effects we own.</li>
 *   <li><b>Standalone</b> — {@code Server/EffectExtensions/<effectId>.json}, for effects we don't.
 *       Base-game effects like {@code Burn} and {@code Poison} can't be extended inline without
 *       shipping a same-id file that replaces the original.</li>
 * </ul>
 */
public final class EffectExtensionsModule extends JavaPlugin
{
    private static EffectExtensionsModule instance;

    private static ComponentType<EntityStore, EffectStacksComponent> effectStacksType;

    public EffectExtensionsModule(JavaPluginInit init)
    {
        super(init);
        instance = this;
    }

    public static EffectExtensionsModule get() {
        return instance;
    }

    @Override
    protected void setup()
    {
        registerAssets();
        registerEntityRegistry(getEntityStoreRegistry());
        registerCodecs();
    }

    public static ComponentType<EntityStore, EffectStacksComponent> getEffectStacksType() {
        return effectStacksType;
    }

    public void registerAssets()
    {
        // Inline extensions ride the engine's Entity/Effects folder: a SECOND store over the same
        // .json files that reads only each effect's inline "Extensions" block. ItemExtensionStore is
        // already generic over (key, asset, map) and exists purely to silence the per-asset "unused
        // key" warnings that decoding a full effect file produces — reused verbatim rather than cloned.
        AssetRegistry.register(new ItemExtensionStore<>(HytaleAssetStore.builder(EffectExtensionAsset.class, new DefaultAssetMap<>())
                        .setPath("Entity/Effects")
                        .setCodec(EffectExtensionAsset.CODEC)
                        .setKeyFunction(EffectExtensionAsset::getId)
                        .setExtension(".json")
                )
        );

        // Standalone overrides own their files outright, so this is an ordinary store — no unused-key
        // suppression, because an unrecognised key here IS an author error worth warning about.
        // Loads after EntityEffect so the effect ids these files name are resolvable by the time
        // anything reads them.
        AssetRegistry.register(HytaleAssetStore.builder(EffectExtensionOverride.class, new DefaultAssetMap<>())
                .setPath(EffectExtensionOverride.PATH)
                .setCodec(EffectExtensionOverride.CODEC)
                .setKeyFunction(EffectExtensionOverride::getId)
                .setExtension(".json")
                .loadsAfter(EntityEffect.class)
                .build()
        );
    }

    public void registerCodecs()
    {
        // Stacking is framework-owned: every plugin's effects can declare a threshold without each
        // one reinventing a counter. Registered here rather than by a content plugin so the key is
        // always available, and before any asset loads (registerCodecs runs inside setup()).
        EffectExtensions.register(StackingExtension.class, StackingExtension.KEYED_CODEC);
    }

    public void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        // Codec form: stack counts persist. Not every meter is transient — RCT burnout is wear the
        // caster carries, and a relog that wiped it would be a free reset of the technique's only
        // real limiter. Decay still runs, so absence rests you; what survives is your place on the
        // meter. See EffectStacksComponent for why the codec stores ids and relative deadlines.
        effectStacksType = entityRegistry.registerComponent(EffectStacksComponent.class, "AntirEffectStacks", EffectStacksComponent.CODEC);
        entityRegistry.registerSystem(new EffectStackDecaySystem());
    }
}
