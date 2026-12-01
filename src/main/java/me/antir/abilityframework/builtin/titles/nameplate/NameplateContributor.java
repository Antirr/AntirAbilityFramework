package me.antir.abilityframework.builtin.titles.nameplate;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A source of one section of an entity's nameplate.
 *
 * <p>Plugins register contributors with {@link NameplateService#register} to add their own
 * information alongside an entity's name — e.g. AntirTitles contributes the equipped title,
 * ArcaneContent the ARCANE grade, SwordTaleOnline the level.
 *
 * <p>The service sorts contributors by {@link #order()} ascending and joins the non-empty
 * results, so <b>lower order = earlier</b>. The built-in name section sits at order {@code 0};
 * contribute a negative order to sit before the name, a positive order to sit after it.
 *
 * <h2>Implement one of two methods</h2>
 * <ul>
 *   <li>{@link #contribute} — return a plain or marked-up {@code String}. Any colour markup
 *       ({@code <red>}, {@code &c}, {@code <gradient:…>}) is parsed by
 *       {@link NameplateFormatter}, so this is the easy path for text that comes from config.</li>
 *   <li>{@link #contributeSegments} — return {@link NameplateSegment}s directly. Prefer this
 *       when the colour is already structured data (a {@code Grade}'s colour field, a title's
 *       rarity colour), since it skips a markup round-trip and cannot be broken by a stray
 *       {@code &} or {@code <} in a display name.</li>
 * </ul>
 * Implementing neither contributes nothing.
 *
 * <p><b>On colour reaching the screen:</b> contributors should always emit their real colour.
 * How it is drawn is the {@link NameplateRenderer}'s decision. The engine plate takes one colour
 * for the whole plate, so the default {@link NativeNameplateRenderer} tints it with the first
 * coloured section in {@link #order()} order ({@link NameplateService#plateColor}), and the
 * hologram renderer tints each line with its own. Per-run colour reaches surfaces that can draw
 * it (chat) through the segments as-is.
 */
public interface NameplateContributor
{
    /** Stable id used for de-duplication and logging. */
    @Nonnull
    String id();

    /** Sort key; lower renders earlier. The built-in name section is at {@code 0}. */
    default int order() { return 0; }

    /**
     * Produces this contributor's text for the given entity, optionally containing colour
     * markup, or {@code null}/blank to contribute nothing (e.g. the entity has no title, or a
     * config toggle is off).
     *
     * <p>Ignored by contributors that override {@link #contributeSegments}.
     */
    @Nullable
    default String contribute(@Nonnull NameplateContext ctx) { return null; }

    /**
     * Produces this contributor's coloured segments for the given entity, or an empty list to
     * contribute nothing.
     *
     * <p>The default parses {@link #contribute} through {@link NameplateFormatter}. Override to
     * supply colour directly from structured data.
     */
    @Nonnull
    default NameplateText contributeSegments(@Nonnull NameplateContext ctx)
    {
        String text = contribute(ctx);
        if (text == null || text.isBlank()) return NameplateText.empty();
        return NameplateFormatter.parse(text);
    }
}
