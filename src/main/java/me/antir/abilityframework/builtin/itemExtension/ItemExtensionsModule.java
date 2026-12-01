package me.antir.abilityframework.builtin.itemExtension;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensionAsset;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensionStore;
import me.antir.abilityframework.builtin.itemExtension.data.ItemTypeDisplayBake;

public final class ItemExtensionsModule extends JavaPlugin
{
    private static ItemExtensionsModule instance;

    public ItemExtensionsModule(JavaPluginInit init)
    {
        super(init);
        instance = this;
    }

    public static ItemExtensionsModule get() {
        return instance;
    }

    @Override
    protected void setup()
    {
        registerAssets();
        registerEvents(getEventRegistry());
    }

    public void registerAssets()
    {
        // Item extensions ride on the engine's Item/Items folder: a SECOND store over the same
        // .json files that reads only each item's inline "Extensions" block (ItemExtensionStore
        // silences the per-asset "unused key" warnings that decoding a full item file produces).
        //
        // loadsAfter(Item) so the engine's item map is populated by the time our LoadedAssetsEvent
        // fires — ItemTypeDisplayBake reads both stores and hangs off ours for exactly that reason.
        AssetRegistry.register(new ItemExtensionStore<>(HytaleAssetStore.builder(ItemExtensionAsset.class, new DefaultAssetMap<>())
                        .setPath("Item/Items")
                        .setCodec(ItemExtensionAsset.CODEC)
                        .setKeyFunction(ItemExtensionAsset::getId)
                        .setExtension(".json")
                        .loadsAfter(Item.class)
                )
        );
    }

    public void registerEvents(EventRegistry eventRegistry)
    {
        // Bake each item type's extension display into its translation keys at load, so the text
        // exists on the ITEM rather than only on stacks a player has picked up.
        ItemTypeDisplayBake.register(eventRegistry);
    }
}
