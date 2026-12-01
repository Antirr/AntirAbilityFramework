package me.antir.abilityframework.builtin.ability.api.events;

import javax.annotation.Nullable;

/**
 * One line a readout may draw about a cast ("Burnout 4s", "Requires Rank 3"), appended during the
 * Observe stage of a {@link CastRequest}. The framework never reads one.
 *
 * @param icon     asset id drawn beside the text, or null
 * @param text     resolved display text; never matched on
 * @param color    {@code #rrggbbaa}, or null for the default. The short {@code #rrggbb(a)} form
 *                 disconnects the client at runtime
 * @param priority higher sorts first
 */
public record CastNote(@Nullable String icon, String text, @Nullable String color, int priority)
{
    public static final CastNote[] EMPTY_ARRAY = new CastNote[0];

    /** The framework's own refusal notes, so nothing a project adds outranks them. */
    public static final int BLOCKING = 1000;

    public static final int INFO = 0;

    public static CastNote of(String text) {
        return new CastNote(null, text, null, INFO);
    }

    public static CastNote of(String text, @Nullable String color) {
        return new CastNote(null, text, color, INFO);
    }
}
