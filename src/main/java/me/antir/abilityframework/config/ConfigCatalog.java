package me.antir.abilityframework.config;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import org.bson.BsonDocument;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What the hub draws: every registered section, sorted into the areas an operator browses by.
 *
 * <p>This is the one place that turns "a set of config FILES" into "a page an operator navigates".
 * Both halves of that sentence matter. A file is what a save writes, and it never moves; a category
 * is where a setting is LOOKED FOR, and a host may file a section of its own file under a subject
 * some other plugin owns because that is where somebody hunting for it will look. Nothing about the
 * file changes when that happens.
 *
 * <p>Categories and not groups, because the category is the question an operator can answer: the
 * subject they came looking for, not the jar that happened to declare it. {@link #groupOf} and
 * {@link #sections} still answer the other question for anything that needs it, but the hub has not
 * drawn a group since the rail replaced the area grid.
 *
 * <p>Permission is applied here rather than in the pages, so a source an operator cannot edit is
 * absent from the counts as well as from the grid, and a category with nothing they may touch does
 * not offer them a tile that leads to a refusal.
 */
public final class ConfigCatalog
{
    private ConfigCatalog() { }

    /**
     * One tile on a category page: a section of one source.
     *
     * @param path        dotted path into {@code source}'s codec, {@code ""} for its loose root fields
     * @param settings    directly editable keys in the section
     * @param subSections nested sections under it
     * @param changed     leaf values under it that differ from their coded default, recursively
     */
    public record Entry(@Nonnull ConfigSource<?> source, @Nonnull String path, @Nonnull String title,
                        @Nonnull String documentation, @Nonnull String category,
                        int settings, int subSections, int changed)
    {
        /** Action payload identifying this section across sources. */
        @Nonnull
        public String route() {
            return ConfigRoute.encode(source, path);
        }
    }

    /**
     * One tile on the top-level hub.
     *
     * @param titles the section names behind the tile, in page order, for its description line
     */
    public record CategorySummary(@Nonnull ConfigCategories.Category category, int sections, int changed,
                                  @Nonnull List<String> titles) { }

    /** Every section of every source the viewer may edit, in group and then declaration order. */
    @Nonnull
    public static List<Entry> allSections(@Nonnull UUID viewer)
    {
        List<Entry> out = new ArrayList<>();
        for (ConfigSource<?> source : ConfigSources.all())
        {
            if (!ConfigEditing.canEdit(viewer, source)) continue;

            BsonDocument current = source.snapshot();
            BsonDocument defaults = source.defaults();
            if (current == null) continue; // not loaded yet: nothing truthful to show or diff

            BuilderCodec<?> codec = source.codec();

            List<ConfigSchema.Field> rootLeaves = ConfigSchema.leafFieldsOf(codec);
            if (!rootLeaves.isEmpty())
            {
                out.add(new Entry(source, "", source.rootTitle(), source.rootDocumentation(),
                        source.decor().category(""), rootLeaves.size(), 0,
                        ConfigEditing.leafChanges(codec, current, defaults)));
            }

            for (ConfigSchema.Field section : ConfigSchema.sectionsOf(codec))
            {
                if (section.section() == null) continue;
                out.add(new Entry(source, section.key(), section.displayName(),
                        section.documentation() != null ? section.documentation() : "",
                        source.decor().category(section.key()),
                        ConfigSchema.leafFieldsOf(section.section()).size(),
                        ConfigSchema.sectionsOf(section.section()).size(),
                        ConfigEditing.changedCount(current.get(section.key()), defaults.get(section.key()))));
            }
        }
        return out;
    }

    /** The group a section is shown under: its source's, unless that source's decor says otherwise. */
    @Nonnull
    public static String groupOf(@Nonnull Entry entry)
    {
        String declared = entry.source().decor().group(entry.path());
        return declared != null ? declared : entry.source().group();
    }

    /** The sections of one group, in the order the sources declared them. */
    @Nonnull
    public static List<Entry> sections(@Nonnull String groupId, @Nonnull UUID viewer)
    {
        List<Entry> out = new ArrayList<>();
        for (Entry entry : allSections(viewer))
            if (groupOf(entry).equals(groupId)) out.add(entry);
        return out;
    }

    /**
     * The category a section is shown under, with the unnamed ones collected.
     *
     * <p>Decor answers {@code ""} for a section it has nothing to say about, and the hub cannot draw
     * a tile with no name on it, so those land in {@link ConfigCategories#GENERAL} together.
     */
    @Nonnull
    public static String categoryOf(@Nonnull Entry entry)
    {
        String category = entry.category();
        return category.isEmpty() ? ConfigCategories.GENERAL : category;
    }

    /** The sections of one category, across every source, in the order the sources declared them. */
    @Nonnull
    public static List<Entry> inCategory(@Nonnull String category, @Nonnull UUID viewer)
    {
        List<Entry> out = new ArrayList<>();
        for (Entry entry : allSections(viewer))
            if (categoryOf(entry).equals(category)) out.add(entry);
        return out;
    }

    /**
     * The hub tiles: every category anything the viewer may edit is filed under.
     *
     * <p>Built from what is actually THERE rather than from the registry, for the same reason the
     * group tiles did: a category whose plugin is not loaded is not an empty room worth a door. A
     * registered category with nothing in it never gets a tile, and a category in use that nobody
     * registered gets one anyway, dressed by the fallback.
     */
    @Nonnull
    public static List<CategorySummary> categories(@Nonnull UUID viewer)
    {
        Map<String, int[]> tally = new LinkedHashMap<>();      // name -> {sections, changed}
        Map<String, List<String>> titles = new LinkedHashMap<>();

        for (Entry entry : allSections(viewer))
        {
            String category = categoryOf(entry);
            int[] counts = tally.computeIfAbsent(category, name -> new int[2]);
            counts[0]++;
            counts[1] += entry.changed();
            titles.computeIfAbsent(category, name -> new ArrayList<>()).add(entry.title());
        }

        List<String> names = new ArrayList<>(tally.keySet());
        names.sort(Comparator.comparingInt(ConfigCategories::rank).thenComparing(name -> name));

        List<CategorySummary> out = new ArrayList<>(names.size());
        for (String name : names)
            out.add(new CategorySummary(ConfigCategories.get(name), tally.get(name)[0],
                    tally.get(name)[1], List.copyOf(titles.get(name))));
        return out;
    }
}
