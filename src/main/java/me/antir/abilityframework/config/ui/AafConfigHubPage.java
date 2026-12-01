package me.antir.abilityframework.config.ui;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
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
 * The framework's standalone config browser, opened by {@code /aafconfig}.
 *
 * <p>All of the behaviour lives in {@link ConfigHubView}; this page is the window around it. A host
 * that shows the same editor inside its own menu writes its own page against the same view, which is
 * why nothing here knows what a category or a section is.
 */
public class AafConfigHubPage extends InteractiveCustomUIPage<AafConfigHubPage.Data>
        implements ConfigHubView.Host
{
    @Nonnull private final PlayerRef playerRef;
    @Nonnull private final ConfigHubView view;

    /**
     * The ref and store of the event being handled.
     *
     * <p>A view asks to change page without holding either, because everything else it does is a
     * command buffer. Stashing them on the way in is what lets the host answer that request; they are
     * only ever read inside the call they were set for.
     */
    @Nullable private Ref<EntityStore> eventRef;
    @Nullable private Store<EntityStore> eventStore;

    public AafConfigHubPage(@Nonnull PlayerRef playerRef, @Nullable String categoryId)
    {
        super(playerRef, CustomPageLifetime.CanDismiss, Data.CODEC);
        this.playerRef = playerRef;
        this.view = new ConfigHubView(playerRef.getUuid(), categoryId, AafConfigUi.SKIN, this);
    }

    @Override
    public void build(@Nonnull Ref<EntityStore> ref, @Nonnull UICommandBuilder cmd,
                      @Nonnull UIEventBuilder evt, @Nonnull Store<EntityStore> store)
    {
        cmd.append(AafConfigUi.WINDOW_UI);
        cmd.append("#ContentRegion", AafConfigUi.HUB_UI);
        cmd.set("#PageTitle.Text", view.title());
        cmd.set("#PageSubtitle.Text", view.subtitle());

        view.build(cmd, evt);
    }

    @Override
    public void handleDataEvent(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                                @Nonnull Data data)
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

    /**
     * Opening a section is the only page swap this browser makes.
     *
     * <p>Picking an area is not one: the rail and the tiles share a page, and the view answers a
     * selection with a diff. What the section page is handed is the area it came FROM, so pressing
     * Back on it lands with that rail row lit again.
     */
    @Override
    public void openSection(@Nonnull ConfigRoute route) {
        open(new AafConfigSectionPage(playerRef, route, view.selected()));
    }

    private void open(@Nonnull InteractiveCustomUIPage<?> page)
    {
        if (eventRef == null || eventStore == null) return;
        AafConfigUi.open(eventRef, eventStore, page);
    }

    /** {@code Action} plus the ONE value the acting element carries. */
    public static class Data
    {
        public String action;
        public String value;

        @Nonnull
        public static final BuilderCodec<Data> CODEC = BuilderCodec.builder(Data.class, Data::new)
                .append(new KeyedCodec<>("Action", Codec.STRING), (d, v) -> d.action = v, d -> d.action).add()
                .append(new KeyedCodec<>("@Value", Codec.STRING), (d, v) -> d.value = v, d -> d.value).add()
                .build();
    }
}
