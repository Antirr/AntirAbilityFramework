package me.antir.abilityframework.config;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Text the config editor derives from codec keys, shared so both halves of a page agree on it. */
public final class ConfigText
{
    private ConfigText() { }

    /**
     * A codec key as a heading reads it: {@code GradeDefenceByRank} becomes "Grade Defence By Rank".
     *
     * <p>Boundaries only, never case: a key the author deliberately wrote in one case stays in it.
     */
    @Nonnull
    public static String pretty(@Nullable String id)
    {
        if (id == null || id.isEmpty()) return "";

        String cleaned = id.replace('_', ' ').trim();
        StringBuilder sb = new StringBuilder(cleaned.length() + 6);
        for (int i = 0; i < cleaned.length(); i++)
        {
            char c = cleaned.charAt(i);
            boolean boundary = i > 0 && Character.isUpperCase(c)
                    && !Character.isUpperCase(cleaned.charAt(i - 1))
                    && cleaned.charAt(i - 1) != ' ';
            if (boundary) sb.append(' ');
            sb.append(c);
        }
        return sb.toString();
    }

    /** Cuts on a word boundary where there is one close enough, and mid-word where there is not. */
    @Nonnull
    public static String ellipsise(@Nullable String text, int max)
    {
        if (text == null) return "";
        if (text.length() <= max) return text;

        int cut = text.lastIndexOf(' ', max);
        if (cut < max / 2) cut = max; // one enormous word: a hard cut beats a two-word stub
        return text.substring(0, cut).stripTrailing() + "...";
    }

    /** "3 settings", "1 setting": the count under a tile's title. */
    @Nonnull
    public static String count(int settings, int subSections)
    {
        String text = settings + (settings == 1 ? " setting" : " settings");
        if (subSections > 0)
            text += "  ·  " + subSections + (subSections == 1 ? " sub-section" : " sub-sections");
        return text;
    }
}
