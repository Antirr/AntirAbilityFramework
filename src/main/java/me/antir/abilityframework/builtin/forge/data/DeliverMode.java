package me.antir.abilityframework.builtin.forge.data;

import me.antir.abilityframework.builtin.forge.components.ForgeStationRegistry;

/**
 * Where a finished forge station's yield goes when it completes. Chosen per station at seat time
 * (see {@link ForgeStationRegistry.Slot} / {@link ForgeContent#seat}).
 *
 * <ul>
 *   <li>{@link #GIVE} — hand the item straight to the acting player's inventory (the anvil default:
 *       forging a weapon rewards the smith).</li>
 *   <li>{@link #DROP} — spawn the item as a world pickup on top of the station block.</li>
 * </ul>
 */
public enum DeliverMode
{
    GIVE,
    DROP
}
