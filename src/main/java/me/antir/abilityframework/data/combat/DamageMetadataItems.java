package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import me.antir.abilityframework.builtin.itemExtension.data.IItemExtension;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The {@link IDamageMetadata} types a weapon/tool can carry as an item-extension default. A single
 * {@link #register} call wires both halves a held weapon needs:
 *
 * <ul>
 *   <li>the codec into the list the {@code ItemDamageMetadataSystem} iterates on every hit, and</li>
 *   <li>the same codec into AntirAttributes {@link ItemExtensions} so the item's inline
 *       {@code "Extensions": { ... }} block (and per-stack overrides) actually resolve.</li>
 * </ul>
 *
 * <p>A type registered here must be both an {@link IDamageMetadata} (so it can be stamped onto the
 * event) and an {@link IItemExtension} (so it can live on an item). The descriptor stays optional
 * per item — the stamper only acts when {@link ItemExtensions#get} finds the data on the held item.
 */
public final class DamageMetadataItems
{
    private static final List<KeyedCodec<? extends IDamageMetadata>> CODECS = new CopyOnWriteArrayList<>();

    /**
     * Event flag set by an action that wants its hit to carry ONLY its own authored descriptors —
     * the item stamper skips entirely when this is true (default false = fuse item defaults in).
     */
    public static final MetaKey<Boolean> SUPPRESS = Damage.META_REGISTRY.registerMetaObject(d -> Boolean.FALSE);

    private DamageMetadataItems() {}

    public static <T extends IDamageMetadata & IItemExtension> void register(Class<T> type, KeyedCodec<T> codec)
    {
        CODECS.add(codec);
        ItemExtensions.register(type, codec);
    }

    /** The item-bound descriptor codecs, in registration order. Live view — the stamper iterates it each hit. */
    public static List<KeyedCodec<? extends IDamageMetadata>> codecs() {
        return CODECS;
    }

    public static boolean isEmpty() {
        return CODECS.isEmpty();
    }
}
