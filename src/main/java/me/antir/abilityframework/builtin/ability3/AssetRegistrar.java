package me.antir.abilityframework.builtin.ability3;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.RootInteraction;
import me.antir.abilityframework.builtin.ability3.core.shape.ShapeAsset;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability3.data.asset.ConstructAsset;
import me.antir.abilityframework.builtin.ability3.data.asset.CurveAsset;
import me.antir.abilityframework.builtin.ability3.data.asset.ModifierAsset;
import me.antir.abilityframework.builtin.ability3.data.bundle.BundleAsset;

/**
 * The module's asset stores and their load order. Store paths are relative to the pack's
 * {@code Server/} root; files live in {@code resources/Server/Ability3/…}. The whole tree sits
 * under {@code Ability3/} so that {@code Ability/} belongs to the gen-4 module alone — the two
 * used to register {@code Abilities}, {@code Bundles} and {@code Constructs} at the same paths.
 *
 * <p>Package-private plumbing for {@link AbilitiesModule}, which stays the one public front door —
 * callers keep asking {@code AbilitiesModule.getAbilityAssetMap()} and friends.
 */
final class AssetRegistrar
{
    private static AssetStore<String, AbilityAsset, IndexedLookupTableAssetMap<String, AbilityAsset>> abilityStore;
    private static AssetStore<String, CurveAsset, IndexedLookupTableAssetMap<String, CurveAsset>> curveStore;
    private static AssetStore<String, ShapeAsset, IndexedLookupTableAssetMap<String, ShapeAsset>> shapeStore;
    private static AssetStore<String, ConstructAsset, IndexedLookupTableAssetMap<String, ConstructAsset>> constructStore;
    private static AssetStore<String, ModifierAsset, IndexedLookupTableAssetMap<String, ModifierAsset>> modifierStore;
    private static AssetStore<String, BundleAsset, DefaultAssetMap<String, BundleAsset>> bundleStore;

    private AssetRegistrar() {}

    static void register()
    {
        curveStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, CurveAsset.class, new IndexedLookupTableAssetMap<>(CurveAsset[]::new))
                .setPath("Ability3/Curves")
                .setCodec(CurveAsset.MAP_CODEC)
                .setKeyFunction(CurveAsset::getId)
                .setReplaceOnRemove(CurveAsset::getUnknownFor)
                .build());

        shapeStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, ShapeAsset.class, new IndexedLookupTableAssetMap<>(ShapeAsset[]::new))
                .setPath("Ability3/Shapes")
                .setCodec(ShapeAsset.MAP_CODEC)
                .setKeyFunction(ShapeAsset::getId)
                .setReplaceOnRemove(ShapeAsset::getUnknownFor)
                .build());

        constructStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, ConstructAsset.class, new IndexedLookupTableAssetMap<>(ConstructAsset[]::new))
                .setPath("Ability3/Constructs")
                .setCodec(ConstructAsset.MAP_CODEC)
                .setKeyFunction(ConstructAsset::getId)
                .setReplaceOnRemove(ConstructAsset::getUnknownFor)
                .loadsAfter(CurveAsset.class)
                .loadsAfter(ShapeAsset.class)
                // Stat/cause/effect refs resolve at link; never compile before the engine
                // stores load (barrier subtypes' sure-hit hooks reference effects too).
                .loadsAfter(EntityStatType.class)
                .loadsAfter(DamageCause.class)
                .loadsAfter(EntityEffect.class)
                .build());

        modifierStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, ModifierAsset.class, new IndexedLookupTableAssetMap<>(ModifierAsset[]::new))
                .setPath("Ability3/Modifier")
                .setCodec(ModifierAsset.MAP_CODEC)
                .setKeyFunction(ModifierAsset::getId)
                .setReplaceOnRemove(ModifierAsset::getUnknownFor)
                .build());

        // Reusable parameterized action bundles (Abilities/Bundles/*.json). Loaded before
        // abilities so RunBundle references resolve on the first compile; a bundle reload also
        // recompiles abilities (onBundlesLoaded) so order is never load-bearing.
        bundleStore = AssetRegistry.register(HytaleAssetStore.builder(BundleAsset.class, new DefaultAssetMap<String, BundleAsset>())
                .setPath("Ability3/Bundles")
                .setCodec(BundleAsset.CODEC)
                .setKeyFunction(BundleAsset::getId)
                // A bundle's resolved content is the same actions/queries an ability is made of,
                // referencing the same engine assets — load after them so the bundle-load recompile
                // resolves cleanly (and abilities, which loadsAfter bundles, see everything).
                .loadsAfter(CurveAsset.class)
                .loadsAfter(ShapeAsset.class)
                .loadsAfter(EntityStatType.class)
                .loadsAfter(DamageCause.class)
                .loadsAfter(RootInteraction.class)
                .build());

        abilityStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, AbilityAsset.class, new IndexedLookupTableAssetMap<>(AbilityAsset[]::new))
                .setPath("Ability3/Abilities")
                .setCodec(AbilityAsset.MAP_CODEC)
                .setKeyFunction(AbilityAsset::getId)
                .setReplaceOnRemove(AbilityAsset::getUnknownFor)
                .loadsAfter(CurveAsset.class)
                .loadsAfter(ShapeAsset.class)
                // Stat/cause refs resolve at link; never compile before the engine stores load.
                .loadsAfter(EntityStatType.class)
                .loadsAfter(DamageCause.class)
                // RunBundle resolves bundles at link; bundles must be registered first.
                .loadsAfter(BundleAsset.class)
                // RunInteraction resolves a RootInteraction ref at link (incl. bundle-inlined ones).
                .loadsAfter(RootInteraction.class)
                .build());
    }

    // ======================== ASSET MAPS ========================
    static IndexedLookupTableAssetMap<String, AbilityAsset> abilityAssetMap() {
        return abilityStore != null ? abilityStore.getAssetMap() : null;
    }

    static IndexedLookupTableAssetMap<String, ConstructAsset> constructAssetMap() {
        return constructStore != null ? constructStore.getAssetMap() : null;
    }

    static IndexedLookupTableAssetMap<String, ModifierAsset> modifierAssetMap() {
        return modifierStore != null ? modifierStore.getAssetMap() : null;
    }

    static IndexedLookupTableAssetMap<String, CurveAsset> curveAssetMap() {
        return curveStore != null ? curveStore.getAssetMap() : null;
    }

    static CurveAsset curveAsset(String id) {
        return curveStore != null ? curveStore.getAssetMap().getAsset(id) : null;
    }

    static IndexedLookupTableAssetMap<String, ShapeAsset> shapeAssetMap() {
        return shapeStore != null ? shapeStore.getAssetMap() : null;
    }
}
