package me.antir.abilityframework.builtin.titles.nameplate;

import com.hypixel.hytale.server.core.asset.type.item.config.ItemQuality;
import me.antir.abilityframework.builtin.titles.TitlesModule;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;
import me.antir.abilityframework.builtin.titles.config.TitleDisplayConfig;
import me.antir.abilityframework.builtin.titles.data.Title;
import me.antir.abilityframework.builtin.titles.ui.ColorUtil;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * Contributes the entity's first equipped title as a coloured nameplate section.
 *
 * <p>Sits at order {@code -10} (just before the base name). Honours the
 * {@link TitleDisplayConfig} master toggle plus the per-audience toggles
 * ({@code ShowTitlesOnPlayers} / {@code ShowTitlesOnNpcs}), so titles can be shown
 * on players, NPCs, both, or neither without touching the shared service.
 *
 * <h2>Colour</h2>
 * The title's {@code DisplayName} is parsed for markup first, so an author can colour sections
 * of a title inline ({@code "<gold>Sovereign</gold> of <dark_red>Ash</dark_red>"}). Anything
 * left uncoloured falls back to the title's accent: its {@code UiAccentColor} override if set,
 * otherwise its rarity's {@link ItemQuality#getTextColor()}. A title with neither stays
 * uncoloured and takes the renderer's default.
 */
public final class TitleNameplateContributor implements NameplateContributor
{
    /** Just before the base name. */
    public static final int ORDER = -10;

    @Override
    @Nonnull
    public String id() {
        return "title";
    }

    @Override
    public int order() {
        return ORDER;
    }

    @Nonnull
    @Override
    public NameplateText contributeSegments(@Nonnull NameplateContext ctx)
    {
        TitleDisplayConfig cfg = TitlesModule.get().getDisplayConfig();
        if (!cfg.isShowInNameplate()) return NameplateText.empty();
        if (ctx.isPlayer() && !cfg.isShowTitlesOnPlayers()) return NameplateText.empty();
        if (!ctx.isPlayer() && !cfg.isShowTitlesOnNpcs()) return NameplateText.empty();

        TitleComponent comp = ctx.component(TitleComponent.getComponentType());
        if (comp == null) return NameplateText.empty();

        Title title = resolveFirstEquipped(comp);
        if (title == null) return NameplateText.empty();

        return coloured(title);
    }

    /**
     * The title's display name as coloured segments: authored markup wins per segment, and the
     * title's accent fills whatever is left uncoloured.
     *
     * <p>Shared with the chat prefix so both render a title identically.
     */
    @Nonnull
    public static NameplateText coloured(@Nonnull Title title)
    {
        String displayName = title.getDisplayName();
        if (displayName == null || displayName.isBlank()) return NameplateText.empty();
        return NameplateFormatter.parse(displayName).withDefaultColor(ColorUtil.accentHex(title));
    }

    /** Resolves the first equipped title asset, or {@code null} if none is equipped or loaded. */
    @Nullable
    public static Title resolveFirstEquipped(@Nonnull TitleComponent comp)
    {
        List<String> equipped = comp.getEquippedTitleIds();
        if (equipped.isEmpty()) return null;
        return Title.getAssetMap().getAsset(equipped.get(0));
    }
}
