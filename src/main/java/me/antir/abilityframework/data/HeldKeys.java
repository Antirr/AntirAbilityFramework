package me.antir.abilityframework.data;

import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;

/**
 * Which keys the HELD ITEM speaks for, so a system writing the engine's per-entity {@code Interactions}
 * component leaves them to it.
 *
 * <p>One rule, asked by every writer that should give way to the hand (a stance's {@code Bound} yield,
 * the Ability7 binder), so the two cannot come to disagree about whether a pickaxe keeps Pick.
 *
 * <ul>
 * <li>Any binding counts, authored or inherited. {@code Item.processConfig} merges the
 *     {@code UnarmedInteractions} sets into every item's map, so Primary, Use, Pick and Ability3 are
 *     bound on every item there is, and a pickaxe mining or a block placing is the item's behaviour
 *     whether its file wrote it or not.</li>
 * <li>Ability2 and Ability3 never count. {@code InteractionContext.forInteraction} sends those two to
 *     the ability bench whenever anything is held, so the item's own entry is never read; the entity's
 *     {@code Interactions} component is asked before the bench, so an override there is the only way
 *     they do anything with an item in hand.</li>
 * <li>An item that drives a loadout of its own (binds {@code SwapTo}, as every kit item does) speaks for
 *     EVERY key, including those two. A kit item is the complete answer to its keys; whatever it needs
 *     on the bench keys it gets from the systems that restore an item's own roots there.</li>
 * </ul>
 */
public final class HeldKeys
{
    private HeldKeys() {}

    /** Whether {@code type} belongs to the held item. False for a bare hand. */
    public static boolean owns(@Nullable Item held, @Nonnull InteractionType type)
    {
        if (held == null) return false;
        if (drivesLoadout(held)) return true;
        if (type == InteractionType.Ability2 || type == InteractionType.Ability3) return false;

        Map<InteractionType, String> map = held.getInteractions();
        return map != null && map.get(type) != null;
    }

    /**
     * Whether the item focuses a loadout itself. It does that through a {@code SwapTo} root, and no
     * vanilla item and no {@code UnarmedInteractions} set binds {@code SwapTo}, so a binding there is
     * always the item's own.
     */
    public static boolean drivesLoadout(@Nullable Item held)
    {
        if (held == null) return false;
        Map<InteractionType, String> map = held.getInteractions();
        return map != null && map.get(InteractionType.SwapTo) != null;
    }
}
