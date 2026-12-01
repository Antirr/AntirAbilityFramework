package me.antir.abilityframework.builtin.itemExtension.data;

import com.hypixel.hytale.assetstore.event.LoadedAssetsEvent;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.UpdateType;
import com.hypixel.hytale.protocol.packets.assets.UpdateTranslations;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.asset.type.item.config.metadata.ItemDisplayMetadata;
import com.hypixel.hytale.server.core.event.events.player.PlayerReadyEvent;
import com.hypixel.hytale.server.core.modules.i18n.I18nModule;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Folds each item TYPE's inline {@link ItemExtensionAsset#EXTENSIONS_KEY} block into display text
 * once at asset load and publishes it as a translation, so extension data rides with the item itself
 * instead of waiting for a stack to land in somebody's inventory.
 *
 * <p>This is the same move the engine makes for weapon damage — {@code computeWeaponData} runs off
 * {@code LoadedAssetsEvent} for {@code Item} and bakes a {@code DamageBreakdown} onto {@code ItemWeapon},
 * which then ships inside the item packet. We cannot copy it literally: our text reaches a client
 * through {@code ItemDisplayMetadata}, which exists only as per-stack metadata ({@code ItemStack.getDisplayName}
 * reads it and falls back to the item's translation), and the item packet carries translation KEYS
 * rather than composed messages. The translation is therefore the asset-level channel — and it is the
 * one the engine itself uses for generated item text, in {@code I18nModule}'s {@code LoadedAssetsEvent}
 * handler for {@code BlockType}, which synthesises {@code server.items.<id>.bench.*} the same way.
 *
 * <p>Nothing new is authored. The value is generated from the {@code Extensions} block already in the
 * item's JSON and written to the key the item ALREADY resolves — {@link Item#getDescriptionTranslationKey()}
 * defaults to {@code server.items.<id>.description} — so the item asset is never touched and no
 * packet cache needs invalidating.
 *
 * <p><b>Where the layer boundary sits.</b> Type-level defaults (grade, family, granted abilities)
 * belong here and show everywhere, including the creative inventory, ground drops and container
 * previews, with no stack in existence. Anything that varies per stack — a seeded roll, stored cursed
 * energy, an imbue, a holder-dependent verdict — stays per-stack metadata, and
 * {@link ItemExtensions#applyDisplay} folds the whole tooltip for those stacks only.
 *
 * <p><b>Never eats its own output.</b> The fold starts from the item's authored text, which lives at
 * the key we are about to overwrite. Before first publishing a key, its original value is copied to a
 * shadow key ({@value #BASE_PREFIX}) that both this bake and {@code applyDisplay} read from, so
 * repeated loads (a hot-reloaded item JSON) rebuild the same value instead of compounding.
 */
public final class ItemTypeDisplayBake
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Generated values are authored in one language; the engine falls other languages back to it. */
    private static final String LANGUAGE = "en-US";

    /** Prefix of the shadow key holding an item's pre-bake authored text. */
    static final String BASE_PREFIX = "aaf.itemExtension.base.";

    /** Every key this bake has published, replayed to each joining client after the engine's Init. */
    private static final Map<String, String> PUBLISHED = new ConcurrentHashMap<>();

    /** Lang key → the value it held before the first bake overwrote it. */
    private static final Map<String, String> ORIGINAL = new ConcurrentHashMap<>();

    /** Lang key → the item that claimed it, so two items sharing one key can't overwrite each other. */
    private static final Map<String, String> CLAIMED = new ConcurrentHashMap<>();

    private ItemTypeDisplayBake() {}

    // ======================== WIRING ========================
    /**
     * Hooks the bake to the extension store's load. It listens on {@link ItemExtensionAsset} rather
     * than {@link Item} because that store declares {@code loadsAfter(Item.class)} — by the time our
     * assets land the engine's item map is populated, which the reverse ordering would not guarantee.
     */
    public static void register(@Nonnull EventRegistry eventRegistry)
    {
        eventRegistry.register(LoadedAssetsEvent.class, ItemExtensionAsset.class, ItemTypeDisplayBake::onExtensionsLoaded);
        // Join-time delivery. The engine sends UpdateType.Init from its own message map, which never
        // contains generated keys, so each player is handed ours as an AddOrUpdate afterwards.
        eventRegistry.registerGlobal(PlayerReadyEvent.class, event -> sendTo(event.getPlayerRef()));
    }

    private static void onExtensionsLoaded(
            @Nonnull LoadedAssetsEvent<String, ItemExtensionAsset, DefaultAssetMap<String, ItemExtensionAsset>> event)
    {
        bake(event.getLoadedAssets().keySet());
    }

    // ======================== BAKING ========================
    private static void bake(@Nonnull Collection<String> itemIds)
    {
        DefaultAssetMap<String, Item> items = Item.getAssetMap();
        if (items == null) return;

        Map<String, String> updates = new LinkedHashMap<>();
        int baked = 0;
        for (String itemId : itemIds)
        {
            Item item = items.getAsset(itemId);
            if (item == null) continue;

            String nameKey = item.getTranslationKey();
            String descriptionKey = item.getDescriptionTranslationKey();
            if (!claim(nameKey, itemId) || !claim(descriptionKey, itemId)) continue;

            // Capture first: base() below resolves through the shadow key once one exists.
            captureOriginal(updates, nameKey);
            captureOriginal(updates, descriptionKey);

            ItemDisplayMetadata folded = ItemExtensions.foldType(item, base(nameKey), base(descriptionKey));
            if (folded == null) continue; // item type declares no extensions that contribute display

            publish(updates, nameKey, folded.getName());
            publish(updates, descriptionKey, folded.getDescription());
            baked++;
        }

        if (updates.isEmpty()) return;

        Universe universe = Universe.get();
        if (universe != null) universe.broadcastPacketNoCache(new UpdateTranslations(UpdateType.AddOrUpdate, updates));

        LOGGER.atInfo().log("Baked item extension display for %d of %d item types (%d translation keys)",
                baked, itemIds.size(), updates.size());
    }

    /**
     * The item's own authored text for {@code key}, as a message that survives this bake overwriting
     * that key — the shadow copy once one exists, the key itself before the first bake, and empty
     * when the item never had text there (so a missing key is never rendered as its own name).
     */
    @Nonnull
    static Message base(@Nonnull String key)
    {
        if (ORIGINAL.containsKey(key)) return Message.translation(BASE_PREFIX + key);
        if (PUBLISHED.containsKey(key)) return Message.empty(); // ours, and there was nothing before it
        return hasMessage(key) ? Message.translation(key) : Message.empty();
    }

    /** The item's pre-bake name text — what {@link ItemExtensions#applyDisplay} folds a stack from. */
    @Nonnull
    static Message baseName(@Nonnull Item item) {
        return base(item.getTranslationKey());
    }

    /** The item's pre-bake description text — what {@link ItemExtensions#applyDisplay} folds a stack from. */
    @Nonnull
    static Message baseDescription(@Nonnull Item item) {
        return base(item.getDescriptionTranslationKey());
    }

    /** Copies a key's authored value aside before we overwrite it, once, and ships the copy. */
    private static void captureOriginal(@Nonnull Map<String, String> updates, @Nonnull String key)
    {
        if (ORIGINAL.containsKey(key) || PUBLISHED.containsKey(key)) return;

        String value = message(key);
        if (value == null) return; // nothing authored here — base() resolves to empty

        ORIGINAL.put(key, value);
        String shadow = BASE_PREFIX + key;
        PUBLISHED.put(shadow, value);
        updates.put(shadow, value);
    }

    /** Renders a folded message to markup and queues it if it differs from what is already published. */
    private static void publish(@Nonnull Map<String, String> updates, @Nonnull String key, @Nullable Message value)
    {
        if (value == null) return;

        String markup = MessageMarkup.render(value, LANGUAGE);
        if (markup.isEmpty() || markup.equals(PUBLISHED.get(key))) return;

        PUBLISHED.put(key, markup);
        updates.put(key, markup);
    }

    /**
     * Reserves a translation key for one item. An item may author a shared {@code TranslationProperties}
     * key; baking two different items into it would let the last one loaded win silently, so the
     * second claimant is skipped and reported instead.
     */
    private static boolean claim(@Nonnull String key, @Nonnull String itemId)
    {
        String owner = CLAIMED.putIfAbsent(key, itemId);
        if (owner == null || owner.equals(itemId)) return true;

        LOGGER.atWarning().log("Item %s shares translation key '%s' with %s — skipping its extension display bake",
                itemId, key, owner);
        return false;
    }

    // ======================== DELIVERY ========================
    private static void sendTo(@Nonnull Ref<EntityStore> ref)
    {
        if (PUBLISHED.isEmpty() || !ref.isValid()) return;

        PlayerRef playerRef = ref.getStore().getComponent(ref, PlayerRef.getComponentType());
        if (playerRef == null) return;

        playerRef.getPacketHandler().writeNoCache(new UpdateTranslations(UpdateType.AddOrUpdate, new HashMap<>(PUBLISHED)));
    }

    @Nullable
    private static String message(@Nonnull String key)
    {
        I18nModule i18n = I18nModule.get();
        return i18n == null ? null : i18n.getMessage(LANGUAGE, key);
    }

    private static boolean hasMessage(@Nonnull String key) {
        return message(key) != null;
    }
}
