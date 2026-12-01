package me.antir.abilityframework.config.ui;

import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.ui.Anchor;
import com.hypixel.hytale.server.core.ui.ItemGridSlot;
import com.hypixel.hytale.server.core.ui.Value;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import me.antir.abilityframework.config.ConfigText;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.util.List;

/** Painting one tile: the parts every grid in the editor shares. */
public final class ConfigCards
{
    private ConfigCards() { }

    /** Roughly what a tile's description box holds before it has to be cut. */
    private static final int CARD_DESC_CHARS = 165;

    /**
     * A tile's description: trimmed to what the box holds, with the whole of it on hover.
     *
     * <p>Config documentation runs to several hundred characters, and a Label does not clip to its
     * anchor, so the long ones spill out of the bottom of their card and over the row beneath. A tile
     * is a summary and cannot grow (a wrap grid needs uniform cells), so it takes as much as it can
     * show; the full text is one hover away, and the section's own page carries it under every field.
     *
     * <p>The tooltip goes on {@code #CardButton}, never on the label: the button covers the whole
     * card, so it is the only part of the tile a cursor can hit.
     */
    public static void paintDoc(@Nonnull UICommandBuilder cmd, @Nonnull ConfigSkin skin,
                                @Nonnull String cardSelector, @Nullable String documentation)
    {
        String doc = documentation != null ? documentation : "";
        cmd.set(cardSelector + " #CardDesc.Text", ConfigText.ellipsise(doc, CARD_DESC_CHARS));
        tooltip(cmd, skin, cardSelector + " #CardButton", doc);
    }

    /** The "3 changed" chip a tile carries when anything under it differs from its coded default. */
    public static void paintBadge(@Nonnull UICommandBuilder cmd, @Nonnull String cardSelector, int changed)
    {
        cmd.set(cardSelector + " #CardBadge.Visible", changed > 0);
        if (changed > 0) cmd.set(cardSelector + " #CardBadge.Text", changed + " changed");
    }

    /**
     * The tile's artwork: a real game item in its slot, and the edge stripe in the section's colour.
     *
     * <p>An id the server does not know draws an empty slot rather than failing, so bad art costs a
     * picture and never the page.
     */
    public static void paintArt(@Nonnull UICommandBuilder cmd, @Nonnull String cardSelector,
                                @Nonnull String itemId, @Nonnull String accent)
    {
        paintIcon(cmd, cardSelector + " #CardIcon", itemId);
        cmd.set(cardSelector + " #CardAccent.Background", accent);
    }

    /**
     * Fills a one-slot {@code ItemGrid} with a game item, wherever it is.
     *
     * <p>Split out of {@link #paintArt} for the rail, whose rows carry the same kind of icon under
     * different ids and no accent stripe of their own to tint.
     */
    public static void paintIcon(@Nonnull UICommandBuilder cmd, @Nonnull String gridSelector,
                                 @Nonnull String itemId)
    {
        cmd.set(gridSelector + ".Slots", new ItemGridSlot[]{ new ItemGridSlot(new ItemStack(itemId, 1)) });
    }

    /**
     * Shows one tile at {@code width}, or collapses it.
     *
     * <p>Both the flag AND the anchor, always. Visibility alone leaves the tile's size behind as a
     * hole in the wrapped grid, which reads as a filter that scattered the results rather than one
     * that shortened the list.
     *
     * <p>The width is passed rather than read off the skin because a tile is drawn wider than it is
     * authored: see {@link ConfigSkin#cardWidthFor(int)}. Restoring the authored width here would
     * shrink every survivor of a filter and leave the band of slack back at the edge.
     */
    public static void show(@Nonnull UICommandBuilder cmd, @Nonnull ConfigSkin skin,
                            @Nonnull String cardSelector, boolean show, int width)
    {
        cmd.set(cardSelector + ".Visible", show);

        Anchor anchor = new Anchor();
        anchor.setWidth(Value.of(show ? width : 0));
        anchor.setHeight(Value.of(show ? skin.cardHeight() : 0));
        anchor.setRight(Value.of(show ? skin.cardGap() : 0));
        anchor.setBottom(Value.of(show ? skin.cardGap() : 0));
        cmd.setObject(cardSelector + ".Anchor", anchor);
    }

    /** Hover text, with the skin's style: an unstyled tooltip lays itself out off the side of the screen. */
    public static void tooltip(@Nonnull UICommandBuilder cmd, @Nonnull ConfigSkin skin,
                               @Nonnull String selector, @Nullable String text)
    {
        if (text == null || text.isEmpty())
        {
            cmd.setNull(selector + ".TooltipText");
            // TooltipTextSpans cannot be cleared with a null: its client setter rejects one outright,
            // which disconnects the player mid-page. An empty list says the same thing and survives.
            cmd.set(selector + ".TooltipTextSpans", List.of());
            return;
        }

        Value<String> style = skin.tooltipStyle();
        if (style != null) cmd.set(selector + ".TextTooltipStyle", style);
        cmd.set(selector + ".TooltipText", text);
    }
}
