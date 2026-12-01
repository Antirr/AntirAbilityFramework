package me.antir.abilityframework.config.ui;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.config.ConfigRoute;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * One config section in the framework's own window. The behaviour is {@link ConfigSectionView}; this
 * is the frame around it, and the memory of which category the operator came in through so Back can
 * return them there rather than to the top.
 */
public class AafConfigSectionPage extends InteractiveCustomUIPage<AafConfigHubPage.Data>
        implements ConfigSectionView.Host
{
    @Nonnull private final PlayerRef playerRef;
    @Nonnull private final ConfigRoute route;
    @Nullable private final String categoryId;
    @Nonnull private final ConfigSectionView view;

    @Nullable private Ref<EntityStore> eventRef;
    @Nullable private Store<EntityStore> eventStore;

    public AafConfigSectionPage(@Nonnull PlayerRef playerRef, @Nonnull ConfigRoute route,
                                @Nullable String categoryId)
    {
        super(playerRef, CustomPageLifetime.CanDismiss, AafConfigHubPage.Data.CODEC);
        this.playerRef = playerRef;
        this.route = route;
        this.categoryId = categoryId;
        this.view = new ConfigSectionView(playerRef.getUuid(), route.source(), route.path(),
                AafConfigUi.SKIN, this);
    }

    @Override
    public void build(@Nonnull Ref<EntityStore> ref, @Nonnull UICommandBuilder cmd,
                      @Nonnull UIEventBuilder evt, @Nonnull Store<EntityStore> store)
    {
        cmd.append(AafConfigUi.WINDOW_UI);
        cmd.append("#ContentRegion", AafConfigUi.SECTION_UI);
        cmd.set("#PageTitle.Text", view.title());
        cmd.set("#PageSubtitle.Text", view.subtitle());

        view.build(cmd, evt);
    }

    @Override
    public void handleDataEvent(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                                @Nonnull AafConfigHubPage.Data data)
    {
        super.handleDataEvent(ref, store, data);
        if (data.action == null) return;

        eventRef = ref;
        eventStore = store;
        try
        {
            view.handle(data.action, data.value);
        }
        finally
        {
            eventRef = null;
            eventStore = null;
        }
    }

    // ======================== VIEW HOST ========================
    @Override
    public void send(@Nonnull UICommandBuilder cmd) {
        sendUpdate(cmd, null, false);
    }

    @Override
    public void openSection(@Nonnull ConfigRoute target)
    {
        if (eventRef == null || eventStore == null) return;
        AafConfigUi.open(eventRef, eventStore, new AafConfigSectionPage(playerRef, target, categoryId));
    }

    @Override
    public void back()
    {
        if (eventRef == null || eventStore == null) return;

        // A nested section goes back to its PARENT section, not out to the grid: the strip of
        // sub-sections is how the operator got here, and skipping it would lose their place.
        String path = route.path();
        int dot = path.lastIndexOf('.');
        if (dot > 0)
        {
            AafConfigUi.open(eventRef, eventStore, new AafConfigSectionPage(playerRef,
                    new ConfigRoute(route.source(), path.substring(0, dot)), categoryId));
            return;
        }

        AafConfigUi.open(eventRef, eventStore, new AafConfigHubPage(playerRef, categoryId));
    }
}
