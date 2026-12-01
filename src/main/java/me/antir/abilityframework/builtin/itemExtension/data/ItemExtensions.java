package me.antir.abilityframework.builtin.itemExtension.data;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.asset.type.item.config.metadata.ItemDisplayMetadata;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Static facade for reading and writing typed {@link IItemExtension} data on items — the analogue
 * of {@code ItemStack#getDisplayName}/{@code getDisplayDescription}, generalised to any extension
 * type subclassing {@link IItemExtension}.
 *
 * <p><b>Resolution order</b> (same as the engine's display-name lookup): a per-stack metadata
 * override first ({@link ItemStack#getFromMetadataOrNull}), then the item-type default authored
 * inline in the item's JSON {@link ItemExtensionAsset#EXTENSIONS_KEY} block. This is the
 * "auto-attach to any item of that type" behaviour — no per-stack write is needed for the default
 * to resolve.
 *
 * <p><b>Addressing</b>: every overload has a precise {@link KeyedCodec} form (e.g.
 * {@code CurseData.KEYED_CODEC}, which for a multi-valued extension may be array-typed like
 * {@code EnchantmentData.KEYED_CODEC} → {@code EnchantmentData[]}) and a convenience {@link Class}
 * form resolved through {@link #register}. Register each extension type once at module setup.
 */
public final class ItemExtensions
{
    private ItemExtensions() {}

    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Type → its keyed codec, for the {@link Class}-addressed overloads. */
    private static final Map<Class<?>, KeyedCodec<?>> BY_CLASS = new LinkedHashMap<>();
    /** Extension key → its keyed codec; registration-ordered so display folding is deterministic. */
    private static final Map<String, KeyedCodec<?>> BY_KEY = new LinkedHashMap<>();

    /**
     * Registers an extension type so it can be resolved by {@link Class} in {@link #get} / {@link #with}
     * AND decoded from an item's inline {@link ItemExtensionAsset#EXTENSIONS_KEY} block. Call once per
     * type at module {@code setup()} (before any item asset loads). For a single-valued extension pass
     * {@code (CurseData.class, CurseData.KEYED_CODEC)}; for a multi-valued (array) extension pass the
     * array type {@code (EnchantmentData[].class, EnchantmentData.KEYED_CODEC)}.
     *
     * <p>Registering also makes the key authorable at the TOP LEVEL of an item's JSON (see
     * {@link ItemExtensionAssetCodec}), so the key must not collide with one the engine's {@code Item}
     * asset owns — a collision is rejected here, at {@code setup()}, rather than surfacing as a broken
     * item at asset load.
     */
    public static <T> void register(@Nonnull Class<T> type, @Nonnull KeyedCodec<T> codec)
    {
        String key = codec.getKey();
        String reserved = reservedReason(key);
        if (reserved != null)
        {
            throw new IllegalArgumentException("Item extension key '" + key + "' is reserved (" + reserved
                    + "). An extension may be authored as a top-level key of an item's JSON, which shares the root"
                    + " namespace with the engine's own Item asset — the engine's store would decode '" + key
                    + "' as its own field and fail the item's load. Rename the extension.");
        }

        BY_CLASS.put(type, codec);
        BY_KEY.put(key, codec);
    }

    /**
     * Why {@code key} can't be an extension key, or null when it's free. Only the ROOT key is
     * constrained: an extension's own inner field names are decoded by its own codec and are never
     * compared against anything, because the engine's {@code Item} store skips the whole subtree of
     * a root key it doesn't know without parsing it.
     */
    @Nullable
    private static String reservedReason(@Nonnull String key)
    {
        if (key.isEmpty()) return "an extension key cannot be empty";
        if (key.charAt(0) == '$') return "'$' keys are the engine's editor metadata and are dropped before any codec sees them";
        if (ItemExtensionAsset.EXTENSIONS_KEY.equals(key)) return "it is the nested extension block's own key";
        if ("Version".equals(key)) return "the codec version field";
        if (engineItemKeys().contains(key)) return "the engine's Item asset declares a field by that name";
        return null;
    }

    /**
     * Every root key the engine's {@code Item} asset owns, read off {@link Item#CODEC} rather than
     * hardcoded so it stays correct across Hytale updates: the declared fields of the codec and each
     * of its parents, plus the id and {@code Parent} keys the asset layer injects. Computed once, on
     * the first {@link #register} — well after the engine's classes have loaded.
     */
    @Nonnull
    private static Set<String> engineItemKeys()
    {
        if (ENGINE_ITEM_KEYS != null) return ENGINE_ITEM_KEYS;

        Set<String> keys = new HashSet<>();
        keys.add(Item.CODEC.getKeyCodec().getKey());
        keys.add(Item.CODEC.getParentCodec().getKey());
        BuilderCodec<?> root = Item.CODEC instanceof BuilderCodec<?> builderCodec ? builderCodec : null;
        for (BuilderCodec<?> codec = root; codec != null; codec = codec.getParent())
        {
            keys.addAll(codec.getEntries().keySet());
        }

        ENGINE_ITEM_KEYS = keys;
        return keys;
    }

    private static Set<String> ENGINE_ITEM_KEYS;

    /** The codec registered for an inline extension key ({@code "Curse"}…), or null. Used by {@link ItemExtensionsCodec} and ability ops. */
    @Nullable
    public static KeyedCodec<?> codecForKey(@Nonnull String key)
    {
        return BY_KEY.get(key);
    }

    /** The registered inline extension keys ({@code "SAO"}, {@code "Curse"}…) — for diagnostics. */
    @Nonnull
    public static Set<String> registeredKeys()
    {
        return Collections.unmodifiableSet(new LinkedHashSet<>(BY_KEY.keySet()));
    }

    /** The registered extension types — for diagnostics. */
    @Nonnull
    public static Set<Class<?>> registeredClasses()
    {
        return Collections.unmodifiableSet(new LinkedHashSet<>(BY_CLASS.keySet()));
    }

    /**
     * The extension under {@code codec}'s key for this stack: a per-stack override if present,
     * otherwise the item-type inline default — walking the item's PARENT chain so a child item
     * inherits a parent's inline {@code "Extensions"} (our sidecar store doesn't itself resolve
     * {@code Parent}). Returns null when nothing in the chain declares it.
     */
    @Nullable
    public static <T> T get(@Nonnull ItemStack stack, @Nonnull KeyedCodec<T> codec)
    {
        T fromStack;
        try
        {
            fromStack = stack.getFromMetadataOrNull(codec);
        }
        catch (RuntimeException e)
        {
            // The stack carries LEGACY/incompatible metadata for this key (e.g. an enum value the
            // codec no longer defines) — treat the per-stack override as absent so one bad stack can't
            // break the caller; the item-type default below still applies. See get(Item, codec).
            LOGGER.atWarning().log("Ignoring undecodable '%s' metadata on item %s: %s", codec.getKey(), stack.getItemId(), e.toString());
            fromStack = null;
        }
        if (fromStack != null) return fromStack;
        return get(stack.getItem(), codec);
    }

    /**
     * The item-type inline default for {@code codec}'s key, walking the item's PARENT chain — the
     * resolution {@link #get(ItemStack, KeyedCodec)} falls back to, but WITHOUT any per-stack override.
     * Use this when only the item asset is in hand (e.g. an {@code ItemSlotFilter}, which is handed an
     * {@code Item}, not a stack). Returns null when nothing in the chain declares it.
     */
    @Nullable
    public static <T> T get(@Nullable Item item, @Nonnull KeyedCodec<T> codec)
    {
        DefaultAssetMap<String, ItemExtensionAsset> map = ItemExtensionAsset.getAssetMap();
        if (map == null) return null;
        // Bounded walk: a malformed Parent chain (a cycle, or an item that is its own parent) must
        // never spin the caller forever — no real item hierarchy comes anywhere near this deep.
        Item cur = item;
        for (int depth = 0; cur != null && depth < MAX_PARENT_DEPTH; cur = parentOf(cur), depth++)
        {
            ItemExtensionAsset asset = map.getAsset(cur.getId());
            if (asset != null)
            {
                try
                {
                    T value = asset.getOrNull(codec);
                    if (value != null) return value;
                }
                catch (RuntimeException e)
                {
                    // A malformed inline default for this key shouldn't break classification — skip it.
                    LOGGER.atWarning().log("Ignoring undecodable '%s' default on item %s: %s", codec.getKey(), cur.getId(), e.toString());
                }
            }
        }
        return null;
    }

    /** Hard cap on the {@code Parent}-chain walk, guarding against cyclic/pathological hierarchies. */
    private static final int MAX_PARENT_DEPTH = 64;

    /** As {@link #get(Item, KeyedCodec)}, resolving the codec from a {@link #register}ed type. */
    @Nullable
    public static <T> T get(@Nullable Item item, @Nonnull Class<T> type)
    {
        @SuppressWarnings("unchecked")
        KeyedCodec<T> codec = (KeyedCodec<T>) BY_CLASS.get(type);
        return codec != null ? get(item, codec) : null;
    }

    /** The item this one inherits from ({@code "Parent"}), or null at the root of the chain. */
    @Nullable
    private static Item parentOf(@Nonnull Item item)
    {
        AssetExtraInfo.Data data = item.getData();
        Object parentKey = data != null ? data.getParentKey() : null;
        return parentKey instanceof String parentId ? Item.getAssetMap().getAsset(parentId) : null;
    }

    /** As {@link #get(ItemStack, KeyedCodec)}, resolving the codec from a {@link #register}ed type. */
    @Nullable
    public static <T> T get(@Nonnull ItemStack stack, @Nonnull Class<T> type)
    {
        @SuppressWarnings("unchecked")
        KeyedCodec<T> codec = (KeyedCodec<T>) BY_CLASS.get(type);
        return codec != null ? get(stack, codec) : null;
    }

    /**
     * Stamps an extension onto a SPECIFIC stack as a per-stack override, returning the new stack
     * (the engine's {@code ItemStack} is immutable for metadata). A null {@code value} clears it.
     */
    @Nonnull
    public static <T> ItemStack with(@Nonnull ItemStack stack, @Nonnull KeyedCodec<T> codec, @Nullable T value)
    {
        return stack.withMetadata(codec, value);
    }

    /**
     * As {@link #with(ItemStack, KeyedCodec, Object)}, resolving the codec from the value's
     * {@link #register}ed runtime type — the convenience form for single-valued extensions, e.g.
     * {@code ItemExtensions.with(stack, curse)}.
     */
    @Nonnull
    public static ItemStack with(@Nonnull ItemStack stack, @Nonnull IItemExtension value)
    {
        @SuppressWarnings("unchecked")
        KeyedCodec<IItemExtension> codec = (KeyedCodec<IItemExtension>) BY_CLASS.get(value.getClass());
        if (codec == null)
        {
            throw new IllegalArgumentException("No extension codec registered for " + value.getClass().getName()
                    + " — call ItemExtensions.register(...) for it, or use with(stack, codec, value).");
        }
        return stack.withMetadata(codec, value);
    }

    /**
     * Folds every registered extension present on the stack (per-stack override or item-type inline
     * default) through its {@link IItemExtension#transformName}/{@link IItemExtension#transformDescription},
     * and returns the stack carrying the resulting {@link ItemDisplayMetadata} — what the client
     * tooltip renders.
     *
     * <p><b>Per-stack only.</b> Item-TYPE extension display is baked into the item's translation keys
     * at asset load by {@link ItemTypeDisplayBake}, which reaches every appearance of the item —
     * creative inventory, ground drops, container previews — with no stack in existence. A stack that
     * carries no override of its own therefore needs no metadata at all, and one still holding a copy
     * from before the bake existed has it cleared here so it cannot show stale text forever.
     *
     * <p>A stack that DOES carry an override is folded whole rather than layered on top of the baked
     * value: a per-stack extension REPLACES its item-type default (see {@link #get}), so the type-level
     * lines for that key must be rebuilt, not appended to. The fold restarts from the item's authored
     * text via {@link ItemTypeDisplayBake#baseName} — the pre-bake original, so the type-level lines
     * are produced once, not twice — which also keeps it idempotent (no {@code +1 +1} on reapply).
     */
    @Nonnull
    public static ItemStack applyDisplay(@Nonnull ItemStack stack)
    {
        if (!hasStackOverride(stack)) return withDisplay(stack, null);

        Item item = stack.getItem();
        ItemDisplayMetadata folded = fold(codec -> get(stack, codec),
                ItemTypeDisplayBake.baseName(item), ItemTypeDisplayBake.baseDescription(item));
        return withDisplay(stack, folded);
    }

    /**
     * Writes the folded display onto the stack, or clears it for a null fold — returning the SAME
     * instance when the stack already says exactly this.
     *
     * <p>The identity guarantee is load-bearing, not an optimisation. {@code InventoryChangeEvent} is
     * fired from an {@code EntityTickingSystem} that drains container changes through
     * {@code commandBuffer.invoke}, so it arrives a TICK after the write that caused it. A writer that
     * produces a fresh {@code ItemStack} every pass — which {@code withMetadata} does unconditionally —
     * therefore re-arms its own trigger forever, one write per tick, and no same-call-stack re-entrancy
     * guard can see it. Comparison is on the encoded Bson so a genuinely changed fold still lands
     * exactly once.
     */
    @Nonnull
    private static ItemStack withDisplay(@Nonnull ItemStack stack, @Nullable ItemDisplayMetadata display)
    {
        BsonValue next = display == null ? null : ItemDisplayMetadata.CODEC.encode(display);
        BsonDocument current = stack.getFromMetadataOrNull(ItemDisplayMetadata.KEY, Codec.BSON_DOCUMENT);
        if (next == null ? current == null : next.equals(current)) return stack;

        return stack.withMetadata(ItemDisplayMetadata.KEY, next);
    }

    /**
     * Folds only the item TYPE's inline defaults — the stack-free half of {@link #applyDisplay}, used
     * by {@link ItemTypeDisplayBake} to produce the text published against the item's translation
     * keys. Returns null when the item type declares nothing that contributes display.
     */
    @Nullable
    public static ItemDisplayMetadata foldType(@Nonnull Item item, @Nonnull Message name, @Nonnull Message description)
    {
        return fold(codec -> get(item, codec), name, description);
    }

    /** Whether any registered extension is written on this specific stack, as opposed to its item type. */
    private static boolean hasStackOverride(@Nonnull ItemStack stack)
    {
        for (KeyedCodec<?> codec : BY_KEY.values())
        {
            try
            {
                if (stack.getFromMetadataOrNull(codec) != null) return true;
            }
            catch (RuntimeException ignored)
            {
                // Undecodable legacy metadata — treated as absent, exactly as get(stack, codec) does.
            }
        }
        return false;
    }

    /**
     * The shared fold: runs every registered extension the {@code resolver} finds through its
     * name/description transforms and {@link IItemExtension#describe}, then assembles the sections.
     * Returns null when nothing contributed.
     */
    @Nullable
    private static ItemDisplayMetadata fold(@Nonnull Function<KeyedCodec<?>, Object> resolver,
                                            @Nonnull Message name, @Nullable Message description)
    {
        ItemDescriptionBuilder sections = new ItemDescriptionBuilder();

        boolean changed = false;
        for (KeyedCodec<?> codec : BY_KEY.values())
        {
            Object value = resolver.apply(codec);
            if (value instanceof IItemExtension ext)
            {
                name = ext.transformName(name);
                description = ext.transformDescription(description);
                ext.describe(sections);
                changed = true;
            }
            else if (value instanceof Object[] array)
            {
                for (Object element : array)
                {
                    if (element instanceof IItemExtension ext)
                    {
                        name = ext.transformName(name);
                        description = ext.transformDescription(description);
                        ext.describe(sections);
                        changed = true;
                    }
                }
            }
        }
        // Sectioned assembly: the (legacy-transformed) base text slots at SECTION_DESCRIPTION,
        // every describe() contribution around it in weight order.
        if (!sections.isEmpty()) description = sections.build(description);
        return changed ? new ItemDisplayMetadata(name, description) : null;
    }
}
