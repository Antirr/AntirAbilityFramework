package me.antir.abilityframework.builtin.effectExtension.data;

/**
 * Marker for typed data attached to an {@code EntityEffect} definition — the effect-side analogue of
 * {@code IItemExtension} (items), {@code IDamageMetadata} (damage events) and {@code IDataExtension}
 * (per-entity ability data).
 *
 * <p>It exists because the engine's {@code EntityEffect} codec is a closed key list: there is no
 * metadata map, no components array and no polymorphic payload field, so a plugin has nowhere to
 * author its own data. This seam adds one — an {@code "Extensions"} block decoded by a sidecar store
 * riding the engine's own {@code Entity/Effects} folder, exactly as {@code ItemExtensionAsset} rides
 * {@code Item/Items}.
 *
 * <p>Like {@code IItemExtension} this carries no codec method; the contract is a convention — each
 * implementation exposes {@code public static final KeyedCodec<T> KEYED_CODEC}, whose key is the JSON
 * key of its block, and registers itself once at module setup via
 * {@link EffectExtensions#register(Class, com.hypixel.hytale.codec.KeyedCodec)}.
 *
 * <p>Deliberately empty: unlike items, effect definitions have no tooltip to fold into, so there is
 * nothing every extension must implement. Effects carry behaviour, and behaviour is read by whichever
 * system owns it.
 */
public interface IEffectExtension {}
