package me.antir.abilityframework.config.ui;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.Value;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** The framework's own skin for the shared config views, and the way in to its window. */
public final class AafConfigUi
{
    private AafConfigUi() { }

    public static final String WINDOW_UI = "Aaf/Config/ConfigWindow.ui";
    public static final String HUB_UI = "Aaf/Config/HubContent.ui";
    public static final String SECTION_UI = "Aaf/Config/SectionContent.ui";

    /**
     * The framework window's own numbers.
     *
     * <p>{@code 1320} is the authored 1400-wide window less its frame and the page's own padding.
     * Nothing in the custom-UI protocol reports a laid-out size back to the server, so this is a
     * measured constant: it only decides how many tiles the view believes fit on a line.
     */
    @Nonnull
    public static final ConfigSkin SKIN = new ConfigSkin(
            "Aaf/Config/Card.ui",
            "Aaf/Config/Category.ui",
            "Aaf/Config/RailRow.ui",
            "Aaf/Config/Row.ui",
            "Aaf/Config/RowJson.ui",
            Value.ref("Aaf/Config/Styles.ui", "TooltipStyle"),
            1320, 336, 124, 12, 165);

    /** Opens a page for this player, if they are still in a world that has them. */
    public static void open(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                            @Nullable InteractiveCustomUIPage<?> page)
    {
        if (page == null) return;
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player != null) player.getPageManager().openCustomPage(ref, store, page);
    }
}
