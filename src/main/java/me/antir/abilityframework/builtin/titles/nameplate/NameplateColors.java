package me.antir.abilityframework.builtin.titles.nameplate;

import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.server.core.entity.nameplate.NameColor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Bridges the pipeline's {@code #RRGGBB} strings and the engine's nameplate colour.
 *
 * <p>The engine {@code Nameplate} carries ONE optional RGB {@link Color} for the whole plate, sent
 * with the text in {@code NameplateUpdate}. For players the same colour also tints their entry in
 * the map's player list ({@code ServerPlayerListSystems.OnNameplateColorChange} rebroadcasts the
 * entry when it changes). So a plate cannot be multi-coloured; a renderer picks one colour per
 * plate, see {@link NameplateText#dominantColor()} and {@link NameplateService#plateColor}.
 *
 * <p>The engine also ships eleven presets matching the game's palette as {@link NameColor}. They
 * are accepted by name wherever a colour is configured ({@link NameplateSegment#canonicalizeHex})
 * and as markup tags ({@code <LegendaryGold>}, {@code <kweebec_green>}).
 */
public final class NameplateColors
{
    private NameplateColors()
    {}

    /**
     * The {@code #RRGGBB} of the engine preset called {@code name}, or {@code null} if there is no
     * such preset. Matching ignores case and underscores, so {@code LegendaryGold},
     * {@code legendarygold} and {@code legendary_gold} all resolve.
     */
    @Nullable
    public static String preset(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return null;

        String key = name.replace("_", "");
        for (NameColor color : NameColor.values())
        {
            if (color.name().equalsIgnoreCase(key)) return fromProtocol(color.toColor());
        }
        return null;
    }

    /**
     * Converts a pipeline colour to the engine's, or {@code null} for no colour (the client then
     * uses its default). Accepts anything {@link NameplateSegment#canonicalizeHex} does.
     */
    @Nullable
    public static Color toProtocol(@Nullable String color)
    {
        String hex = NameplateSegment.canonicalizeHex(color);
        if (hex == null) return null;

        int rgb = Integer.parseInt(hex.substring(1), 16);
        return new Color((byte) (rgb >> 16), (byte) (rgb >> 8), (byte) rgb);
    }

    /** Formats an engine colour as {@code #RRGGBB}. */
    @Nonnull
    public static String fromProtocol(@Nonnull Color color)
    {
        int rgb = (color.red & 0xFF) << 16 | (color.green & 0xFF) << 8 | (color.blue & 0xFF);
        return NameplateSegment.toHex(rgb);
    }
}
