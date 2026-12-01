package me.antir.abilityframework.builtin.titles.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.entity.nameplate.Nameplate;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.titles.TitlesModule;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;
import me.antir.abilityframework.builtin.titles.config.TitleDisplayConfig;
import me.antir.abilityframework.builtin.titles.nameplate.NameplateService;
import me.antir.abilityframework.builtin.titles.data.Title;
import me.antir.abilityframework.builtin.titles.api.events.TitleEquipEvent;
import me.antir.abilityframework.builtin.titles.nameplate.TitleNameplateContributor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * Keeps the player nameplate and the chat-prefix cache in sync whenever
 * a title is equipped or unequipped.
 *
 * <p>Runs after all equip/unequip and synergy handlers so the
 * {@link TitleComponent} already reflects the final equipped state.
 *
 * <p><b>NameplateBuilder:</b> This implementation uses Hytale's native
 * {@link Nameplate} component (plain text). If the NameplateBuilder library
 * is available, replace {@link #applyNameplate} with its rich-text API and
 * keep the rest unchanged.
 */
public class TitleNameplateSystem extends EntityEventSystem<EntityStore, TitleEquipEvent>
{
    public TitleNameplateSystem()
    {
        super(TitleEquipEvent.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return TitleComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull TitleEquipEvent event)
    {
        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        TitleComponent comp = chunk.getComponent(index, TitleComponent.getComponentType());
        if (comp == null) return;

        PlayerRef playerRef = store.getComponent(ref, PlayerRef.getComponentType());
        if (playerRef == null) return;

        // Keep the chat-prefix cache (username-keyed) in sync. Passing the asset rather than its
        // name lets chat render the title in its own colour.
        TitlesModule.get().updatePlayerTitle(playerRef.getUsername(), TitleNameplateContributor.resolveFirstEquipped(comp));

        // ...then recompose the whole nameplate through the shared service so the
        // title line composes with any grade/level lines other plugins contribute. Buffered because
        // this is a system: the store refuses direct structural writes while processing.
        NameplateService.get().refresh(commandBuffer, store, ref);
    }

    /**
     * @deprecated Superseded by {@link NameplateService}, which composes the title
     * with contributions from other plugins (grade, level, ...). Retained only for
     * backwards compatibility with any external caller; the plugin no longer uses it.
     * Writes a plain title+name nameplate directly.
     */
    @Deprecated
    public static void applyNameplate(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref, @Nonnull TitleDisplayConfig cfg, @Nullable String titleName, @Nonnull String username)
    {
        Nameplate nameplate = store.getComponent(ref, Nameplate.getComponentType());
        if (nameplate == null) return;

        if (titleName != null && !titleName.isEmpty())
        {
            nameplate.setText(cfg.formatNameplate(titleName, username));
        }
        else
        {
            nameplate.setText(username);
        }
    }

    /** Returns the display name of the first equipped title, or {@code null} if none are equipped. */
    @Nullable
    public static String resolveFirstEquippedTitle(@Nonnull TitleComponent comp)
    {
        List<String> equipped = comp.getEquippedTitleIds();
        if (equipped.isEmpty()) return null;
        Title title = Title.getAssetMap().getAsset(equipped.get(0));
        return title != null ? title.getDisplayName() : null;
    }
}
