package me.antir.abilityframework.builtin.titles.nameplate;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A fully composed nameplate: the ordered {@link NameplateSegment}s from every contributor,
 * already joined and separated.
 *
 * <p>This is what {@link NameplateService} hands to a {@link NameplateRenderer}. Surfaces that
 * draw per-run colour (chat) walk {@link #segments()}; the engine nameplate takes {@link #plain()}
 * plus one plate colour from {@link #dominantColor()}.
 */
public record NameplateText(@Nonnull List<NameplateSegment> segments)
{
    private static final NameplateText EMPTY = new NameplateText(Collections.emptyList());

    @Nonnull
    public static NameplateText empty() {
        return EMPTY;
    }

    /** Wraps a single uncoloured run. */
    @Nonnull
    public static NameplateText of(@Nonnull String text) {
        return new NameplateText(List.of(NameplateSegment.of(text)));
    }

    public NameplateText
    {
        segments = List.copyOf(segments);
    }

    /**
     * The concatenated text with all colour and style dropped — what the native engine
     * {@code Nameplate} component takes, and the fallback for any renderer that cannot
     * draw colour.
     */
    @Nonnull
    public String plain()
    {
        if (segments.isEmpty()) return "";
        if (segments.size() == 1) return segments.get(0).text();

        StringBuilder out = new StringBuilder();
        for (NameplateSegment segment : segments) out.append(segment.text());
        return out.toString();
    }

    public boolean isEmpty() {
        return segments.isEmpty();
    }

    /** True when this composes to nothing visible — no segments, or only whitespace. */
    public boolean isBlank()
    {
        for (NameplateSegment segment : segments)
        {
            if (!segment.text().isBlank()) return false;
        }
        return true;
    }

    /** True if any segment carries an explicit colour. */
    public boolean hasColor()
    {
        for (NameplateSegment segment : segments)
        {
            if (segment.color() != null) return true;
        }
        return false;
    }

    /**
     * The one colour that best stands for this text, for surfaces that take a single colour (the
     * engine nameplate tints the whole plate, never a run of it). That is the explicit colour
     * covering the most visible characters, so the label of
     * {@code "<dark_gray>[</dark_gray>Special Grade<dark_gray>]</dark_gray>"} wins over its
     * brackets. Ties go to the earlier colour. Uncoloured runs do not compete: a mostly plain
     * line with one coloured word still takes that word's colour.
     *
     * @return {@code #RRGGBB}, or {@code null} when no visible character has a colour
     */
    @Nullable
    public String dominantColor()
    {
        java.util.Map<String, Integer> weights = new java.util.LinkedHashMap<>();
        for (NameplateSegment segment : segments)
        {
            if (segment.color() == null) continue;

            int visible = 0;
            String text = segment.text();
            for (int i = 0; i < text.length(); i++)
            {
                if (!Character.isWhitespace(text.charAt(i))) visible++;
            }
            if (visible > 0) weights.merge(segment.color(), visible, Integer::sum);
        }

        String best = null;
        int bestWeight = 0;
        for (java.util.Map.Entry<String, Integer> entry : weights.entrySet())
        {
            // Strictly greater, so the first colour seen keeps a tie (LinkedHashMap keeps order).
            if (entry.getValue() > bestWeight)
            {
                best = entry.getKey();
                bestWeight = entry.getValue();
            }
        }
        return best;
    }

    /**
     * Fills in {@code color} on every segment that does not already have one.
     *
     * <p>This is how structured colour (a grade's {@code Color} field, a title's rarity colour)
     * combines with authored markup: markup wins where present, the structured colour fills the
     * rest. So {@code "Grade 1"} takes the grade's colour wholesale, while
     * {@code "<gray>[</gray>Grade 1<gray>]</gray>"} keeps its grey brackets and colours only the
     * label.
     */
    @Nonnull
    public NameplateText withDefaultColor(@Nullable String color)
    {
        String normalized = NameplateSegment.canonicalizeHex(color);
        if (normalized == null || segments.isEmpty()) return this;

        List<NameplateSegment> out = new ArrayList<>(segments.size());
        for (NameplateSegment segment : segments)
        {
            out.add(segment.color() == null ? segment.withColor(normalized) : segment);
        }
        return new NameplateText(out);
    }

    /**
     * Merges neighbouring segments that share a colour and style, and drops empty ones.
     *
     * <p>Worth doing before handing text to a per-segment renderer: markup like
     * {@code <red>Special</red> <red>Grade</red>} parses to three runs but draws as one,
     * and the future particle renderer costs a packet entry per run.
     */
    @Nonnull
    public NameplateText compact()
    {
        if (segments.size() < 2) return this;

        List<NameplateSegment> merged = new ArrayList<>(segments.size());
        for (NameplateSegment segment : segments)
        {
            if (segment.isEmpty()) continue;

            if (!merged.isEmpty())
            {
                NameplateSegment previous = merged.get(merged.size() - 1);
                if (java.util.Objects.equals(previous.color(), segment.color())
                        && previous.bold() == segment.bold()
                        && previous.italic() == segment.italic())
                {
                    merged.set(merged.size() - 1, previous.withText(previous.text() + segment.text()));
                    continue;
                }
            }
            merged.add(segment);
        }

        return new NameplateText(merged);
    }
}
