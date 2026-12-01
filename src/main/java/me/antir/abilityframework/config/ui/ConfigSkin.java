package me.antir.abilityframework.config.ui;

import com.hypixel.hytale.server.core.ui.Value;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Everything the shared config views need to know about the page they are drawing into.
 *
 * <p>The views build a whole editor out of element ids ({@code #SettingsList}, {@code #FieldList},
 * {@code #RowInput}) and never touch a style, so one implementation can render inside two different
 * windows: the framework's own admin page and a host's menu tab, each with its own chrome, fonts and
 * palette. What a host supplies here is the markup that owns those ids, plus the handful of numbers
 * that cannot be read back from the client.
 *
 * <h2>Why the widths are given, not measured</h2>
 * Nothing in the custom-UI protocol reports a laid-out size back to the server, so the wrap grid's
 * arithmetic (how many tiles fit on a line, therefore how tall a category block is) has to be done
 * against a width the host states. Being a few pixels out costs a row of slack; guessing wildly puts
 * a tile past the edge.
 *
 * @param cardUi             tile fragment, carrying {@code #CardName}, {@code #CardCount},
 *                           {@code #CardDesc}, {@code #CardIcon}, {@code #CardAccent},
 *                           {@code #CardBadge} and {@code #CardButton}
 * @param categoryUi         the block holding a wrapping {@code #CatGrid}
 * @param railUi             one row of the hub's category rail: {@code #RailIcon},
 *                           {@code #RailName}, {@code #RailCount}, {@code #RailDot},
 *                           {@code #RailActive} and {@code #RailButton}
 * @param rowUi              editable key: the {@code #Row*} ids, with a single-line {@code #RowInput}
 * @param rowJsonUi          the same ids with a multi-line {@code #RowInput}, for raw JSON values
 * @param tooltipStyle       style reference for hover text, or {@code null} to leave tooltips unstyled
 * @param contentWidth       usable width of the page body, for the wrap arithmetic
 * @param cardWidth          authored tile width, restored when a filter un-hides a tile
 * @param cardHeight         authored tile height
 * @param cardGap            spacing the tile's own anchor already reserves to its right and below
 * @param rowDocCharsPerLine documentation characters that fit on one line of a row at this width
 */
public record ConfigSkin(@Nonnull String cardUi, @Nonnull String categoryUi, @Nonnull String railUi,
                         @Nonnull String rowUi, @Nonnull String rowJsonUi,
                         @Nullable Value<String> tooltipStyle,
                         int contentWidth, int cardWidth, int cardHeight, int cardGap,
                         int rowDocCharsPerLine)
{
    /** Width of the hub's category rail, and the gap between it and the tiles beside it. */
    public static final int RAIL_WIDTH = 288, RAIL_GAP = 16;

    /** Height of one rail row, including the space its anchor reserves beneath itself. */
    public static final int RAIL_ROW_HEIGHT = 40, RAIL_ROW_GAP = 4;

    /** What is left for the tiles once the rail has taken its share. */
    public int paneWidth() {
        return Math.max(cardWidth, contentWidth - RAIL_WIDTH - RAIL_GAP);
    }

    /**
     * How many tiles fit across {@code width}. At least one, however narrow the host claims to be.
     *
     * <p>{@link #cardWidth} is read as a MINIMUM here, not as the size a tile will be: see
     * {@link #cardWidthFor(int)}.
     */
    public int tilesPerRow(int width) {
        return Math.max(1, width / (cardWidth + cardGap));
    }

    /**
     * What a tile is actually drawn at, so a row of them fills {@code width} exactly.
     *
     * <p>The fragment authors one width and the hub writes another. That is deliberate: how much
     * room the tiles get depends on the rail beside them and on which window the skin is for, and
     * the authored number cannot know either. It stays the minimum, and the leftover that used to
     * sit as a band of nothing at the right-hand edge is divided among the tiles on the line
     * instead. The section page's sub-section tiles take the authored width, because they have the
     * page to themselves.
     */
    public int cardWidthFor(int width)
    {
        int perRow = tilesPerRow(width);
        return Math.max(cardWidth, (width - perRow * cardGap) / perRow);
    }

    /** Height of a block holding {@code tiles} tiles laid out across {@code width}. */
    public int gridHeight(int width, int tiles)
    {
        if (tiles <= 0) return 0;
        int perRow = tilesPerRow(width);
        return ((tiles + perRow - 1) / perRow) * (cardHeight + cardGap);
    }
}
