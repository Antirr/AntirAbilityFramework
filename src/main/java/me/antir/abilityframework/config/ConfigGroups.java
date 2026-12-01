package me.antir.abilityframework.config;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The top level of the config editor: the handful of boxes every section is sorted into.
 *
 * <p>A group is PRESENTATION, not ownership. A host puts a section in the framework group because
 * that is where an operator looking for ability, title or skill-tree behaviour will look for it, and
 * the row still saves to whichever file declared it. Keeping the two apart is what lets the framework
 * group show the framework's own configs next to the host's ability HUD settings without either file
 * moving.
 *
 * <p>Groups are registered, not enumerated, so a host that ships one plugin sees one group and never
 * meets the extra click.
 */
public final class ConfigGroups
{
    private ConfigGroups() { }

    /** Id of the group the framework's own configs land in. */
    public static final String FRAMEWORK = "aaf";

    /**
     * One box on the hub.
     *
     * @param id          stable id, used in the page actions
     * @param displayName tile title
     * @param description one line under the title
     * @param icon        game item id whose generated icon dresses the tile
     * @param accent      8-digit colour for the tile's edge stripe
     * @param order       lower sorts first
     */
    public record Group(@Nonnull String id, @Nonnull String displayName, @Nonnull String description,
                        @Nonnull String icon, @Nonnull String accent, int order) { }

    @Nonnull private static final Map<String, Group> GROUPS = new ConcurrentHashMap<>();

    static
    {
        register(new Group(FRAMEWORK, "AAF",
                "Ability framework, titles and skill trees: the settings that belong to the framework rather than to any one game mode.",
                "Weapon_Staff_Mithril", "#7fb2ffff", 0));
    }

    public static void register(@Nonnull Group group) {
        GROUPS.put(group.id(), group);
    }

    /**
     * The group with this id, or a plain stand-in carrying the id as its name.
     *
     * <p>Never null: a section placed in a group nobody registered is a naming slip, and hiding that
     * section would be a far worse answer than showing it under a dull tile.
     */
    @Nonnull
    public static Group get(@Nonnull String id)
    {
        Group group = GROUPS.get(id);
        if (group != null) return group;
        return new Group(id, id, "", "Deco_Lever", "#ccb588ff", 100);
    }

    @Nullable
    public static Group find(@Nonnull String id) {
        return GROUPS.get(id);
    }

    /** Every registered group, lowest order first. */
    @Nonnull
    public static List<Group> all()
    {
        List<Group> out = new ArrayList<>(GROUPS.values());
        out.sort(Comparator.comparingInt(Group::order).thenComparing(Group::id));
        return out;
    }
}
