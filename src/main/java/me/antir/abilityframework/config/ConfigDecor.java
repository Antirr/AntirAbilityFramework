package me.antir.abilityframework.config;

import javax.annotation.Nonnull;

/**
 * How one source's sections are dressed and sorted on the hub.
 *
 * <p>All four answers are keyed by the section's dotted PATH ({@code ""} for the root's own loose
 * fields, {@code "Posture"}, {@code "NpcThreat.Profiles"}), never by position: the sections come out
 * of a codec, so a hand-kept list would drift the moment a config class was added, and an index-based
 * palette would recolour a section's neighbours when one was inserted above it.
 *
 * <p>Every method has a working default, so a source that registers no decor still arrives dressed:
 * a generic icon and an accent hashed from the key, one group, no categories.
 */
public interface ConfigDecor
{
    @Nonnull ConfigDecor DEFAULT = new ConfigDecor() { };

    /**
     * Accents a section falls back to, chosen by hashing its key.
     *
     * <p>Deliberately a small, well separated set: the accent's job is to tell one card from the next
     * down a long wrapped grid, and a continuous hue would give neighbours colours nobody can tell
     * apart.
     */
    @Nonnull String[] FALLBACK_ACCENTS = {
            "#ccb588ff", "#7fb2ffff", "#88ddaaff", "#c79bffff",
            "#ffa76aff", "#6ad6d6ff", "#ff8fb8ff", "#b8cf6aff"
    };

    @Nonnull String FALLBACK_ICON = "Deco_Lever";

    /**
     * Which group this section belongs under, or {@code null} to take the source's own group.
     *
     * <p>This is the seam that makes grouping presentational: a host can hand a section of its own
     * file to the framework group without the file changing at all.
     */
    default String group(@Nonnull String path) {
        return null;
    }

    /**
     * Heading this section sits under inside its group, or {@code ""} for the group's opening block.
     *
     * <p>A group with forty sections is a wall; the categories are what turn it back into a page an
     * operator can scan. A category nobody names collects the leftovers, so a new config class is
     * never lost by forgetting to list it.
     */
    @Nonnull
    default String category(@Nonnull String path) {
        return "";
    }

    /** Order of the categories inside a group. Any category not listed follows, alphabetically. */
    @Nonnull
    default String[] categoryOrder() {
        return new String[0];
    }

    /**
     * Game item whose generated icon dresses the tile.
     *
     * <p>An {@code ItemGrid} holding one {@code ItemStack} draws that item's icon, so a tile gets
     * real, consistent artwork for the cost of one item id: no PNG to author, no atlas to keep in
     * step. An id the server does not know draws an empty slot rather than failing, so a typo here
     * costs a picture, never the page.
     */
    @Nonnull
    default String icon(@Nonnull String path) {
        return FALLBACK_ICON;
    }

    @Nonnull
    default String accent(@Nonnull String path) {
        return FALLBACK_ACCENTS[Math.floorMod(path.hashCode(), FALLBACK_ACCENTS.length)];
    }
}
