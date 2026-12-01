package me.antir.abilityframework.builtin.itemExtension.data;

import com.hypixel.hytale.server.core.Message;

import javax.annotation.Nonnull;

/**
 * Marker for a typed unit of item data, modelled on the engine's {@code ItemDisplayMetadata}: each
 * implementation is a small data class exposing its own {@code static KEYED_CODEC} (a
 * {@link com.hypixel.hytale.codec.KeyedCodec} naming the key it serialises under) so it can be
 * authored inline in an item's JSON {@link ItemExtensionAsset#EXTENSIONS_KEY} block and read/written
 * generically through {@link ItemExtensions}.
 *
 * <p>Subclass this to add a new kind of item data (see {@link EnchantmentData}),
 * register it once via {@link ItemExtensions#register}, then resolve it on any stack with
 * {@link ItemExtensions#get}. The optional {@code transform*} hooks let an extension contribute to
 * an item's display name/description.
 */
public interface IItemExtension
{
    @Nonnull
    default Message transformName(@Nonnull Message name) { return name; }

    @Nonnull
    default Message transformDescription(@Nonnull Message description) { return description; }

    /**
     * Sectioned description contribution — the composable successor to
     * {@link #transformDescription}: add lines under the {@link ItemDescriptionBuilder}
     * weight bands (type line up top, attributes, abilities, resource readouts at the
     * bottom) and {@code applyDisplay} assembles every extension's sections in one stable
     * order, with the item's own description text slotted in the middle. An extension
     * using this should leave {@code transformDescription} default.
     */
    default void describe(@Nonnull ItemDescriptionBuilder out) {}
}
