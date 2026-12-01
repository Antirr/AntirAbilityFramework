package me.antir.abilityframework.builtin.ability.api;

import com.hypixel.hytale.protocol.packets.interface_.HudComponent;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.hud.CustomUIHud;
import com.hypixel.hytale.server.core.entity.entities.player.hud.HudManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Shows and hides named custom HUDs for the {@code Hud} verb and {@code SetHud} interaction. The name
 * table lives on {@link AbilityVocabulary} (registered via {@code AbilityModule.registerHud}).
 *
 * <p>Nothing is saved. A HUD whose condition is "owns the thing" also needs a join-time sweep, since a
 * rejoin fires no verb. Show and hide are idempotent.
 */
public final class Huds
{
    private Huds() {}

    /**
     * Builds a named HUD for a player; installation is done by {@link Huds}.
     *
     * @return the HUD, or null to install nothing
     */
    @FunctionalInterface
    public interface HudFactory
    {
        @Nullable
        CustomUIHud create(PlayerRef player);
    }

    // ======================== TABLE ========================
    /** Link time only. */
    @Nullable
    public static HudFactory factory(@Nullable String name) {
        return AbilityVocabulary.hud(name);
    }

    /** Sorted. */
    public static List<String> names() {
        return AbilityVocabulary.hudNames();
    }

    // ======================== SHOWING ========================
    /** @return true only when this call installed it (false also means "already up") */
    public static boolean ensure(@Nullable Player player, @Nullable PlayerRef playerRef, @Nullable String id) {
        return ensure(player, playerRef, id, factory(id));
    }

    public static boolean ensure(@Nullable Player player, @Nullable PlayerRef playerRef, @Nullable String id,
                                 @Nullable HudFactory factory)
    {
        if (player == null || playerRef == null || id == null || id.isEmpty() || factory == null) return false;

        HudManager manager = player.getHudManager();
        if (manager == null || manager.getCustomHud(id) != null) return false;

        CustomUIHud hud = factory.create(playerRef);
        if (hud == null) return false;

        manager.addCustomHud(playerRef, hud);
        return true;
    }

    public static boolean hide(@Nullable Player player, @Nullable PlayerRef playerRef, @Nullable String id)
    {
        if (player == null || playerRef == null || id == null || id.isEmpty()) return false;

        HudManager manager = player.getHudManager();
        if (manager == null || manager.getCustomHud(id) == null) return false;

        manager.removeCustomHud(playerRef, id);
        return true;
    }

    @Nullable
    public static <T extends CustomUIHud> T find(@Nullable PlayerRef playerRef, @Nullable String id, Class<T> type)
    {
        HudManager manager = manager(playerRef);
        if (manager == null || id == null) return null;

        CustomUIHud hud = manager.getCustomHud(id);
        return type.isInstance(hud) ? type.cast(hud) : null;
    }

    /** The only route from a {@code PlayerRef} to a {@code HudManager} is the {@code Player} component. */
    @Nullable
    public static HudManager manager(@Nullable PlayerRef playerRef)
    {
        if (playerRef == null) return null;

        Player player = playerRef.getComponent(Player.getComponentType());
        return player == null ? null : player.getHudManager();
    }

    /**
     * Shows or hides one of the game's own HUD components. Each call sends the whole visible set, so
     * call on transitions only, never per tick.
     */
    public static void setVanilla(@Nullable PlayerRef playerRef, HudComponent component, boolean visible)
    {
        HudManager manager = manager(playerRef);
        if (manager == null) return;

        if (visible) manager.showHudComponents(playerRef, component);
        else manager.hideHudComponents(playerRef, component);
    }
}
