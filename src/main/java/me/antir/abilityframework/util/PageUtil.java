package me.antir.abilityframework.util;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageEvent;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageEventType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.PageManager;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Closing a custom page from the SERVER without killing the player's event channel.
 *
 * <h2>The engine trap this exists for</h2>
 * {@code PageManager} counts outstanding page updates in {@code customPageRequiredAcknowledgments}:
 * every {@code updateLegacyCustomPage} increments it and the client's {@code Acknowledge} brings it
 * back down, and while it is non-zero {@code handleLegacyCustomPageEvent} DROPS every {@code Data}
 * event the client sends. That much is ordinary flow control.
 *
 * <p>What is not is {@code setPage} (and {@code closePage}): dismissing a live custom page increments
 * the same counter, and the {@code SetPage} packet it sends is not a {@code CustomPage}, so no
 * acknowledgement is ever
 * coming for it. The count is left permanently one too high. Nothing resets it except
 * {@code World.onSetupPlayerJoining}, so from the first server-side close onwards the player can
 * open any page they like and click nothing in it until they change world or relog — and nothing is
 * logged anywhere, on either side.
 *
 * <p>{@code CustomUIPage.close()} is {@code setPage(Page.None)}, so every page that closes itself
 * walks into it.
 *
 * <h2>The way round it</h2>
 * Dismiss the page through the manager's own {@code Dismiss} branch first. That is the route the
 * client's own dismissal takes: it runs {@code onDismiss} and clears the legacy page with no
 * increment at all. The {@code closePage} after it then finds no legacy page to charge for and does only
 * what was wanted in the first place: tear down any server-side page and send the packet.
 */
public final class PageUtil
{
    private PageUtil() {}

    /**
     * Closes whatever custom page this player has open, leak-free.
     *
     * <p>A player with no page open is left alone rather than sent a redundant {@code SetPage} —
     * which is also what makes this safe to call on a path that does not know whether the page it
     * wants gone is still up.
     *
     * @return whether a page was actually closed
     */
    public static boolean closeCustomPage(@Nullable Ref<EntityStore> ref, @Nullable Store<EntityStore> store)
    {
        if (ref == null || !ref.isValid() || store == null) return false;

        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return false;

        return closeCustomPage(player.getPageManager(), ref, store);
    }

    /** The same, for a caller that already has the manager in hand. */
    public static boolean closeCustomPage(@Nonnull PageManager pages, @Nonnull Ref<EntityStore> ref,
                                          @Nonnull Store<EntityStore> store)
    {
        if (pages.getCustomPage() == null) return false;

        // Clears the legacy page and runs the page's own onDismiss, WITHOUT the acknowledgement the
        // packet below would otherwise be charged for and never be sent.
        pages.handleLegacyCustomPageEvent(ref, store, new CustomPageEvent(CustomPageEventType.Dismiss, null));
        pages.closePage(ref, store);
        return true;
    }
}
