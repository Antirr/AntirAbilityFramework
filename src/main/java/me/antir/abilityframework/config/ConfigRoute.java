package me.antir.abilityframework.config;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Which section a page action names: one source, one dotted path.
 *
 * <p>A path alone was enough while one file was editable. With several, "Posture" is ambiguous, and
 * the ambiguity would not fail loudly: it would open the wrong file's section and save into it. The
 * separator is {@code /}, which cannot occur in a source id or in a codec key, so decoding is exact
 * rather than a best guess.
 */
public record ConfigRoute(@Nonnull ConfigSource<?> source, @Nonnull String path)
{
    private static final char SEPARATOR = '/';

    @Nonnull
    public static String encode(@Nonnull ConfigSource<?> source, @Nonnull String path) {
        return source.id() + SEPARATOR + path;
    }

    /** The section a {@code sourceId/path} payload names, or {@code null} if that source is gone. */
    @Nullable
    public static ConfigRoute decode(@Nonnull String encoded)
    {
        int cut = encoded.indexOf(SEPARATOR);
        String id = cut < 0 ? encoded : encoded.substring(0, cut);
        String path = cut < 0 ? "" : encoded.substring(cut + 1);

        ConfigSource<?> source = ConfigSources.get(id);
        return source != null ? new ConfigRoute(source, path) : null;
    }

    @Nonnull
    public String encoded() {
        return encode(source, path);
    }
}
