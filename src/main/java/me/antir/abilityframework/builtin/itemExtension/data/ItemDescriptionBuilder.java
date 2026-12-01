package me.antir.abilityframework.builtin.itemExtension.data;

import com.hypixel.hytale.server.core.Message;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Ordered assembly of an item description from independent extension SECTIONS — so several
 * extensions compose one tooltip in a stable layout instead of each wrapping the previous
 * text blindly. An extension contributes through {@link IItemExtension#describe}; each
 * contribution names a section weight, and {@link #build} sorts by weight (stable within a
 * weight, so one extension's own lines keep their order) with the item's base description
 * text slotted at {@link #SECTION_DESCRIPTION}.
 *
 * <p>The weights are an open scale — the named constants are the conventional bands
 * (identity line on top, attributes, the item's own text, granted abilities, resource
 * readouts at the bottom); anything between works.
 */
public final class ItemDescriptionBuilder
{
    /** Identity/type line ("Cursed Tool") — the top of the tooltip. */
    public static final int SECTION_TYPE = 0;
    /** Numeric attributes (damage, stats). */
    public static final int SECTION_ATTRIBUTES = 10;
    /** The item's own authored description text (inserted automatically by {@link #build}). */
    public static final int SECTION_DESCRIPTION = 20;
    /** Granted/held abilities. */
    public static final int SECTION_ABILITIES = 30;
    /** Resource readouts (stored cursed energy, charges) — the bottom of the tooltip. */
    public static final int SECTION_RESOURCE = 40;

    private record Entry(int weight, int order, Message content) {}

    private final List<Entry> entries = new ArrayList<>(4);

    /** Adds one section's content at the given weight (lower = higher up the tooltip). */
    public void add(int weight, @Nonnull Message content)
    {
        entries.add(new Entry(weight, entries.size(), content));
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /**
     * Joins the sections (newline-separated) in weight order, slotting {@code base} — the item's
     * own description text, possibly already reshaped by legacy {@code transformDescription}
     * hooks — at {@link #SECTION_DESCRIPTION}.
     */
    @Nonnull
    public Message build(@Nullable Message base)
    {
        List<Entry> sorted = new ArrayList<>(entries);
        if (base != null) sorted.add(new Entry(SECTION_DESCRIPTION, -1, base));
        sorted.sort((a, b) -> a.weight != b.weight
            ? Integer.compare(a.weight, b.weight)
            : Integer.compare(a.order, b.order));

        Message out = null;
        for (Entry entry : sorted)
        {
            out = out == null ? entry.content : Message.join(out, Message.raw("\n"), entry.content);
        }
        return out != null ? out : Message.raw("");
    }
}
