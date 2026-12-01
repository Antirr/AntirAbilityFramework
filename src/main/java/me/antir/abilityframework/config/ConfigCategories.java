package me.antir.abilityframework.config;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The top level of the config editor: the subject each section is filed under.
 *
 * <p>A category is what an operator is actually hunting by. Somebody looking for the posture bar
 * wants "Combat", not "which jar declared it", and the file a save writes is the same either way.
 * That is why the hub's first screen is categories and the owning plugin is only a heading further
 * in: the division that means something to the person reading the page is the one that gets the
 * tiles.
 *
 * <p>A category's NAME is its id. Decor returns the display string from
 * {@link ConfigDecor#category(String)}, and that string is what the hub keys, orders and routes by,
 * so a category needs no registration to exist. Registering one only dresses it: an icon, an accent
 * and a place in the running order. A category nobody registers still gets a tile, hashed art and a
 * spot after the registered ones, which is how a config class added on a Friday arrives visible
 * rather than lost.
 */
public final class ConfigCategories
{
    private ConfigCategories() { }

    /**
     * Where a section with no category of its own is filed.
     *
     * <p>Decor answers {@code ""} by default, and an unnamed tile is not something a hub can draw.
     * Every such section collects here instead, which keeps a source that registered no decor at all
     * to exactly one tile rather than to none.
     */
    public static final String GENERAL = "General";

    /**
     * One tile on the hub.
     *
     * @param name   display string, and the id the pages route by
     * @param icon   game item id whose generated icon dresses the tile
     * @param accent 8-digit colour for the tile's edge stripe
     * @param order  lower sorts first; unregistered categories follow every registered one
     */
    public record Category(@Nonnull String name, @Nonnull String icon, @Nonnull String accent, int order) { }

    @Nonnull private static final Map<String, Category> CATEGORIES = new ConcurrentHashMap<>();

    public static void register(@Nonnull Category category) {
        CATEGORIES.put(category.name(), category);
    }

    /** Registers several at once, taking the array order as the running order. */
    public static void register(@Nonnull Category... categories)
    {
        for (Category category : categories) register(category);
    }

    @Nullable
    public static Category find(@Nonnull String name) {
        return CATEGORIES.get(name);
    }

    /**
     * The category with this name, dressed by hand or derived.
     *
     * <p>Never null. A section filed under a name nobody registered is a table that has run ahead of
     * its decor, and hiding it would be a far worse answer than a dull tile.
     */
    @Nonnull
    public static Category get(@Nonnull String name)
    {
        Category category = CATEGORIES.get(name);
        if (category != null) return category;

        return new Category(name, ConfigDecor.FALLBACK_ICON,
                ConfigDecor.FALLBACK_ACCENTS[Math.floorMod(name.hashCode(), ConfigDecor.FALLBACK_ACCENTS.length)],
                Integer.MAX_VALUE);
    }

    /**
     * Where {@code name} sorts on the hub.
     *
     * <p>A registered order wins outright, which is why declared ones are pushed past
     * {@link #DECLARED_BASE}: a host that dressed its categories has said where it wants them, and
     * an undressed category from a second plugin must not land in the middle of that run just
     * because its own source listed it first. Anything neither registered nor declared sorts last,
     * alphabetically, by the caller.
     */
    public static int rank(@Nonnull String name)
    {
        Category category = CATEGORIES.get(name);
        if (category != null) return category.order();

        int declared = 0;
        for (ConfigSource<?> source : ConfigSources.all())
            for (String candidate : source.decor().categoryOrder())
            {
                if (candidate.equals(name)) return DECLARED_BASE + declared;
                declared++;
            }

        return Integer.MAX_VALUE;
    }

    /** Where {@link ConfigDecor#categoryOrder()} ranks start, past every sane registered order. */
    private static final int DECLARED_BASE = 1_000_000;

    /** Every registered category, lowest order first. Categories in use but unregistered are not here. */
    @Nonnull
    public static List<Category> all()
    {
        List<Category> out = new ArrayList<>(CATEGORIES.values());
        out.sort(Comparator.comparingInt(Category::order).thenComparing(Category::name));
        return out;
    }
}
