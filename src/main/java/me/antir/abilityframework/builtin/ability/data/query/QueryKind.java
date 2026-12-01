package me.antir.abilityframework.builtin.ability.data.query;

/**
 * How a found thing is held. Closed on purpose (sources are the open extension point): each kind binds
 * into a slot the existing vocabulary already reads, so no verb needs to know about loops.
 */
public enum QueryKind
{
    /** Binds as the subject ({@code "Target": "Target"}). */
    ENTITY("Entities"),
    /** Binds as the block position. */
    BLOCK("Blocks"),
    /** An interned name the caster has (limb, affliction). Binds as {@code $Each}. */
    MEMBER("Members");

    public static final QueryKind[] VALUES = values();

    /** Authored spelling. */
    private final String label;

    QueryKind(String label) {
        this.label = label;
    }

    public String label() {
        return this.label;
    }

    public int bit() {
        return 1 << ordinal();
    }

    /** Label or enum name, case-insensitive; null when unknown. */
    public static QueryKind of(String authored)
    {
        if (authored == null) return null;
        for (QueryKind kind : VALUES)
        {
            if (kind.label.equalsIgnoreCase(authored) || kind.name().equalsIgnoreCase(authored)) return kind;
        }
        return null;
    }

    public static String spellings()
    {
        StringBuilder out = new StringBuilder();
        for (QueryKind kind : VALUES)
        {
            if (out.length() > 0) out.append(", ");
            out.append('"').append(kind.label).append('"');
        }
        return out.toString();
    }
}
