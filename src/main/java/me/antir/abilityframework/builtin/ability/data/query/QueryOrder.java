package me.antir.abilityframework.builtin.ability.data.query;

import javax.annotation.Nullable;

/**
 * Which candidates a {@code Limit} keeps (without one, a capped sweep keeps whatever the spatial tree
 * handed over first).
 *
 * <ul>
 * <li>A sorting order gives up the early exit ({@code QueryCollector.full} stays false) and pays a
 *     bounded insertion per candidate.</li>
 * <li>Entities only: ordering a block volume would hold and sort every position, defeating a cheap
 *     {@code Limit}. A block source wanting an order should emit in it.</li>
 * </ul>
 */
public enum QueryOrder
{
    /** Source order; default and free. */
    SOURCE("Source"),
    /** Distance from the sweep origin. */
    NEAREST("Nearest"),
    FARTHEST("Farthest");

    public static final QueryOrder[] VALUES = values();

    private final String label;

    QueryOrder(String label) {
        this.label = label;
    }

    public String label() {
        return this.label;
    }

    public boolean sorts() {
        return this != SOURCE;
    }

    @Nullable
    public static QueryOrder of(@Nullable String authored)
    {
        if (authored == null) return null;
        for (QueryOrder order : VALUES)
        {
            if (order.label.equalsIgnoreCase(authored) || order.name().equalsIgnoreCase(authored)) return order;
        }
        return null;
    }

    public static String spellings()
    {
        StringBuilder out = new StringBuilder();
        for (QueryOrder order : VALUES)
        {
            if (out.length() > 0) out.append(", ");
            out.append('"').append(order.label).append('"');
        }
        return out.toString();
    }
}
