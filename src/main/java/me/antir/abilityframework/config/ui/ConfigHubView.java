package me.antir.abilityframework.config.ui;

import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.ui.Anchor;
import com.hypixel.hytale.server.core.ui.Value;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import me.antir.abilityframework.config.ConfigCatalog;
import me.antir.abilityframework.config.ConfigCategories;
import me.antir.abilityframework.config.ConfigEditing;
import me.antir.abilityframework.config.ConfigRoute;
import me.antir.abilityframework.config.ConfigSource;
import me.antir.abilityframework.config.ConfigSources;
import me.antir.abilityframework.config.ConfigText;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The browsing half of the config editor: a rail of areas, and the selected area's sections beside it.
 *
 * <p>One screen. The rail down the left names every area anything is filed under; the grid beside it
 * holds that area's sections. Picking a rail row repaints the grid IN PLACE, so the rail never moves
 * and there is nothing to go back from.
 *
 * <h2>What this replaced, twice</h2>
 * It was a grid of PLUGIN tiles you clicked through to reach a plugin's sections. Two plugins is two
 * cards on a page that fits six, and it asked a question an operator cannot answer: somebody hunting
 * for the posture bar knows they want "Combat" and has no idea which jar declared it. So the tiles
 * became AREAS. That fixed the question and not the page — nine cards still stopped two thirds of the
 * way down, and reaching anything still cost a page swap and a Back button to undo it. A rail spends
 * the width the tiles were not using, fills the height, and turns the swap into a repaint.
 *
 * <p>The plugin an area's sections came from is not drawn at all any more. It was tried as a heading
 * inside an area that spans two, and next to a rail already naming what you are looking at, a second
 * caption naming the jar was furniture. {@code ConfigGroups} still exists, and nothing on disk ever
 * depended on it.
 *
 * <h2>Everything is stamped once</h2>
 * Every section of every area is appended at build, and selecting or filtering only changes which
 * tiles are VISIBLE. Re-appending would rebuild the document client-side and throw the scroll back
 * to the top, which reads as the page jumping away from what was being looked at. It also makes the
 * filter free to search across areas rather than within one, which is what somebody typing
 * "posture" while looking at Abilities actually meant.
 */
public final class ConfigHubView
{
    /** What the view cannot do for itself: send a diff, and open a section's page. */
    public interface Host
    {
        void send(@Nonnull UICommandBuilder cmd);

        void openSection(@Nonnull ConfigRoute route);
    }

    private static final String LIST = "#SettingsList";
    private static final String RAIL = "#SettingsRail";
    private static final String BLOCK = LIST + "[0]";
    private static final String GRID = BLOCK + " #CatGrid";

    private static final String RESET_ALL_LABEL = "Restore every setting to default";
    private static final String RESET_ALL_CONFIRM = "Click again to wipe every change";

    /** One stamped tile, kept so selecting and filtering can hide it without asking the catalog again. */
    private record Tile(@Nonnull String selector, @Nonnull String category, @Nonnull String search,
                        @Nonnull String action) { }

    /** One stamped rail row. */
    private record Row(@Nonnull String selector, @Nonnull String category, int sections) { }

    @Nonnull private final UUID viewer;
    @Nonnull private final ConfigSkin skin;
    @Nonnull private final Host host;

    /** Worked out once: how wide the grid is beside the rail, and therefore how wide a tile is. */
    private final int paneWidth;
    private final int cardWidth;

    /**
     * The area the operator asked to land on, from the section page they pressed Back on.
     *
     * <p>Held apart from {@link #selected} because it may name an area that no longer has anything
     * in it by the time the page is built, and the answer to that is the first area rather than a
     * lit row with an empty grid beside it.
     */
    @Nullable private final String requested;

    @Nullable private String selected;

    @Nonnull private final List<Tile> tiles = new ArrayList<>();
    @Nonnull private final List<Row> rows = new ArrayList<>();
    @Nonnull private String filter = "";

    /**
     * Whether the whole-config revert is one click from happening.
     *
     * <p>A confirm step rather than a dialog: this discards every value an operator has ever tuned on
     * the server, and it sits next to a filter box people click at speed. Any other action disarms it,
     * so it never stays hot.
     */
    private boolean resetArmed = false;

    public ConfigHubView(@Nonnull UUID viewer, @Nullable String category, @Nonnull ConfigSkin skin,
                         @Nonnull Host host)
    {
        this.viewer = viewer;
        this.requested = category;
        this.skin = skin;
        this.host = host;
        this.paneWidth = skin.paneWidth();
        this.cardWidth = skin.cardWidthFor(paneWidth);
    }

    @Nonnull
    public String title() {
        return "Settings";
    }

    /**
     * The area whose row is lit right now, for a page about to open a section out of it.
     *
     * <p>Not the one this view was constructed with: selection moved into the page when the area
     * grid became a rail, so the field the host was holding goes stale the moment a row is clicked
     * and a section opened afterwards would send Back to whichever area the page happened to open
     * on.
     */
    @Nullable
    public String selected() {
        return selected;
    }

    /**
     * The same line however the page is being used.
     *
     * <p>There is no second screen to distinguish any more, and the rail says which area is open far
     * better than a subtitle repeating it would.
     */
    @Nonnull
    public String subtitle() {
        return "Server configuration";
    }

    // ======================== BUILD ========================
    public void build(@Nonnull UICommandBuilder cmd, @Nonnull UIEventBuilder evt)
    {
        tiles.clear();
        rows.clear();

        if (!ConfigEditing.canEditAnything(viewer))
        {
            paintLocked(cmd);
            return;
        }

        cmd.set("#SettingsIntro.Text", INTRO);

        List<ConfigCatalog.CategorySummary> categories = ConfigCatalog.categories(viewer);
        selected = pick(categories);

        buildRail(cmd, evt, categories);
        buildTiles(cmd, evt, categories);
        applyVisibility(cmd);
        paintChangedDots(cmd, categories);
        paintSummary(cmd, categories);

        evt.addEventBinding(CustomUIEventBindingType.ValueChanged, "#SearchField",
                EventData.of("Action", "search").append("@Value", "#SearchField.Value"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#ResetAllButton",
                EventData.of("Action", "resetAll"), false);
    }

    /** The sentence over the columns. */
    @Nonnull
    private static final String INTRO =
            "Every value here is the live server config: saving applies it at once, for everyone.";

    /** The area to open on: the one asked for if it still holds anything, else the first. */
    @Nullable
    private String pick(@Nonnull List<ConfigCatalog.CategorySummary> categories)
    {
        if (categories.isEmpty()) return null;

        for (ConfigCatalog.CategorySummary summary : categories)
            if (summary.category().name().equals(requested)) return requested;

        return categories.get(0).category().name();
    }

    /**
     * The refusal. Deliberately the whole page and not an empty grid: a rail over nothing reads as a
     * config with no settings in it rather than as a door that is shut.
     */
    private void paintLocked(@Nonnull UICommandBuilder cmd)
    {
        cmd.set("#SettingsIntro.Text", "Server configuration.");
        cmd.set("#SettingsBody.Visible", false);
        cmd.set("#SearchField.Visible", false);
        cmd.set("#ResetAllButton.Visible", false);
        cmd.set("#SettingsSummary.Text", "");
        cmd.set("#SettingsLocked.Visible", true);
        cmd.set("#SettingsLockedText.Text",
                "These settings change the config for the whole server, so they need the '"
                        + ConfigEditing.DEFAULT_PERMISSION + "' permission (granted to operators by default).");
    }

    /**
     * One rail row per area.
     *
     * <p>An area holding a single section is wired straight to that section. The row would otherwise
     * light itself, draw one tile, and wait for a second click that could only ever land on the one
     * thing already on screen; there is nothing to choose between, so there is nothing to ask.
     */
    private void buildRail(@Nonnull UICommandBuilder cmd, @Nonnull UIEventBuilder evt,
                           @Nonnull List<ConfigCatalog.CategorySummary> categories)
    {
        int index = 0;
        for (ConfigCatalog.CategorySummary summary : categories)
        {
            ConfigCategories.Category category = summary.category();
            String selector = RAIL + "[" + index + "]";
            cmd.append(RAIL, skin.railUi());

            cmd.set(selector + " #RailName.Text", category.name());
            ConfigCards.paintIcon(cmd, selector + " #RailIcon", category.icon());
            // The selection stripe wears the AREA's accent, so the lit row and the tiles beside it
            // are the same colour and the eye can tell at a glance which rail row they came from.
            cmd.set(selector + " #RailActive.Background", category.accent());

            String action = summary.sections() == 1
                    ? "cfg:" + soleRoute(category.name())
                    : "sel:" + category.name();
            evt.addEventBinding(CustomUIEventBindingType.Activating, selector + " #RailButton",
                    EventData.of("Action", action), false);

            rows.add(new Row(selector, category.name(), summary.sections()));
            index++;
        }
    }

    /** The route of the only section in a one-section area. */
    @Nonnull
    private String soleRoute(@Nonnull String category)
    {
        List<ConfigCatalog.Entry> entries = ConfigCatalog.inCategory(category, viewer);
        return entries.isEmpty() ? "" : entries.get(0).route();
    }

    /**
     * Every section of every area, stamped into the one grid.
     *
     * <p>All of them, not just the selected area's: see the class note. The tiles are appended in
     * area order so that a filter spanning areas still lists its matches in the order the rail runs.
     */
    private void buildTiles(@Nonnull UICommandBuilder cmd, @Nonnull UIEventBuilder evt,
                            @Nonnull List<ConfigCatalog.CategorySummary> categories)
    {
        cmd.append(LIST, skin.categoryUi());

        int index = 0;
        for (ConfigCatalog.CategorySummary summary : categories)
        {
            String category = summary.category().name();
            for (ConfigCatalog.Entry entry : ConfigCatalog.inCategory(category, viewer))
            {
                ConfigSource<?> source = entry.source();
                String selector = GRID + "[" + index + "]";
                String action = "cfg:" + entry.route();

                cmd.append(GRID, skin.cardUi());
                cmd.set(selector + " #CardName.Text", entry.title());
                cmd.set(selector + " #CardCount.Text",
                        ConfigText.count(entry.settings(), entry.subSections()));
                ConfigCards.paintDoc(cmd, skin, selector, entry.documentation());
                ConfigCards.paintArt(cmd, selector, source.decor().icon(entry.path()),
                        source.decor().accent(entry.path()));
                ConfigCards.paintBadge(cmd, selector, entry.changed());

                evt.addEventBinding(CustomUIEventBindingType.Activating, selector + " #CardButton",
                        EventData.of("Action", action), false);

                tiles.add(new Tile(selector, category,
                        (entry.title() + " " + entry.path() + " " + entry.documentation())
                                .toLowerCase(Locale.ROOT),
                        action));
                index++;
            }
        }
    }

    /**
     * Which tiles are on screen, and what the rail says about them.
     *
     * <p>With no filter this is simply the selected area. With one it is every match in every area,
     * and the rail goes unlit for the duration: a row still lit while the grid beside it is showing
     * three other areas' sections would be claiming something untrue. The counts turn into match
     * counts at the same time, which is what turns the rail into the answer to "where did that come
     * from".
     */
    private void applyVisibility(@Nonnull UICommandBuilder cmd)
    {
        String needle = filter.trim().toLowerCase(Locale.ROOT);
        boolean searching = !needle.isEmpty();

        Map<String, Integer> matches = new LinkedHashMap<>();
        int visible = 0;

        // Hidden AND collapsed to nothing. A wrap grid lays out on each child's size, so a tile that
        // kept its anchor while invisible would hold its slot and leave a hole in the run; collapsed,
        // the survivors close up and the grid reads as a shorter list rather than a scattered one.
        for (Tile tile : tiles)
        {
            boolean show = searching ? tile.search().contains(needle)
                                     : tile.category().equals(selected);
            ConfigCards.show(cmd, skin, tile.selector(), show, cardWidth);
            if (!show) continue;

            visible++;
            matches.merge(tile.category(), 1, Integer::sum);
        }

        sizeGrid(cmd, visible);

        for (Row row : rows)
        {
            int count = searching ? matches.getOrDefault(row.category(), 0) : row.sections();
            boolean lit = !searching && row.category().equals(selected);

            cmd.set(row.selector() + " #RailCount.Text", String.valueOf(count));
            cmd.set(row.selector() + " #RailActive.Visible", lit);
            cmd.set(row.selector() + " #RailFill.Visible", lit);
            cmd.set(row.selector() + " #RailName.Style.TextColor",
                    lit ? ConfigPalette.SELECTED
                        : (searching && count == 0 ? ConfigPalette.DIM : ConfigPalette.MUTED));
        }

        boolean empty = visible == 0 && !tiles.isEmpty();
        cmd.set("#SettingsNoMatch.Visible", empty);
        if (empty) cmd.set("#SettingsNoMatch.Text", searching
                ? "Nothing here matches '" + filter.trim() + "'."
                : "This area has nothing you can edit.");
    }

    /**
     * Gives the grid exactly the height its visible tiles need.
     *
     * <p>A wrap grid inside a scrolling column has to be told how tall it is: left to the authored
     * height it would either clip its last row away or leave a band of nothing under a short area.
     */
    private void sizeGrid(@Nonnull UICommandBuilder cmd, int visibleTiles)
    {
        int height = skin.gridHeight(paneWidth, visibleTiles);

        Anchor anchor = new Anchor();
        anchor.setHorizontal(Value.of(0));
        anchor.setHeight(Value.of(height));
        cmd.setObject(BLOCK + ".Anchor", anchor);

        Anchor grid = new Anchor();
        grid.setHorizontal(Value.of(0));
        grid.setHeight(Value.of(height));
        cmd.setObject(GRID + ".Anchor", grid);

        cmd.set(BLOCK + ".Visible", visibleTiles > 0);
    }

    private void paintSummary(@Nonnull UICommandBuilder cmd,
                              @Nonnull List<ConfigCatalog.CategorySummary> categories)
    {
        int sections = 0;
        int changed = 0;
        for (ConfigCatalog.CategorySummary summary : categories)
        {
            sections += summary.sections();
            changed += summary.changed();
        }

        cmd.set("#SettingsSummary.Text", categories.size()
                + (categories.size() == 1 ? " area  ·  " : " areas  ·  ")
                + sections + " sections  ·  "
                + (changed == 0 ? "everything at its default"
                                : changed + " values changed from default"));
        cmd.set("#SettingsSummary.Style.TextColor", changed == 0 ? ConfigPalette.DIM : ConfigPalette.PENDING);
        cmd.set("#ResetAllButton.Text", RESET_ALL_LABEL);
        cmd.set("#ResetAllButton.Visible", changed > 0);
    }

    // ======================== EVENTS ========================
    /** @return whether the action belonged to this view */
    public boolean handle(@Nonnull String action, @Nullable String value)
    {
        switch (action)
        {
            case "search" ->
            {
                // Anything that is not the second click disarms: a confirm must not survive the
                // operator wandering off and coming back to a button that now fires immediately.
                disarm();
                filter = value != null ? value : "";
                repaint();
                return true;
            }
            case "resetAll" ->
            {
                resetAll();
                return true;
            }
            default -> { }
        }

        if (action.startsWith("sel:"))
        {
            disarm();
            selected = action.substring(4);
            repaint();
            return true;
        }

        if (action.startsWith("cfg:"))
        {
            ConfigRoute route = ConfigRoute.decode(action.substring(4));
            if (route != null) host.openSection(route);
            return true;
        }

        return false;
    }

    private void repaint()
    {
        UICommandBuilder cmd = new UICommandBuilder();
        applyVisibility(cmd);
        host.send(cmd);
    }

    /** Clears an armed confirm, repainting the button only when it was actually armed. */
    private void disarm()
    {
        if (!resetArmed) return;
        resetArmed = false;

        UICommandBuilder cmd = new UICommandBuilder();
        cmd.set("#ResetAllButton.Text", RESET_ALL_LABEL);
        host.send(cmd);
    }

    /** First click arms the whole-config revert; the second one does it, to every editable source. */
    private void resetAll()
    {
        if (!resetArmed)
        {
            resetArmed = true;
            UICommandBuilder cmd = new UICommandBuilder();
            cmd.set("#ResetAllButton.Text", RESET_ALL_CONFIRM);
            host.send(cmd);
            return;
        }

        resetArmed = false;
        String error = null;
        for (ConfigSource<?> source : ConfigSources.all())
        {
            if (!ConfigEditing.canEdit(viewer, source)) continue;
            String failure = ConfigEditing.restoreAllDefaults(source, viewer);
            if (failure != null && error == null) error = source.displayName() + ": " + failure;
        }

        UICommandBuilder cmd = new UICommandBuilder();
        cmd.set("#ResetAllButton.Text", RESET_ALL_LABEL);

        if (error != null)
        {
            cmd.set("#SettingsSummary.Text", error);
            cmd.set("#SettingsSummary.Style.TextColor", ConfigPalette.ERROR);
            host.send(cmd);
            return;
        }

        repaintChanges(cmd);
        // The summary flipping to "everything at its default", every badge and dot going and the
        // button itself disappearing IS the confirmation: there is nothing left for a message to add.
        cmd.set("#SettingsSummary.Style.TextColor", ConfigPalette.OK);
        host.send(cmd);
    }

    /**
     * Recomputes every tile's changed-count, every rail dot and the summary, in place.
     *
     * <p>In place rather than by re-opening: the grid is stamped once and its bindings stay valid, so
     * a revert costs one badge write per tile instead of a rebuild that would lose the scroll.
     */
    private void repaintChanges(@Nonnull UICommandBuilder cmd)
    {
        Map<String, Integer> changedByAction = new LinkedHashMap<>();
        for (ConfigCatalog.Entry entry : ConfigCatalog.allSections(viewer))
            changedByAction.put("cfg:" + entry.route(), entry.changed());

        for (Tile tile : tiles)
            ConfigCards.paintBadge(cmd, tile.selector(), changedByAction.getOrDefault(tile.action(), 0));

        List<ConfigCatalog.CategorySummary> categories = ConfigCatalog.categories(viewer);
        paintChangedDots(cmd, categories);
        paintSummary(cmd, categories);
    }

    /** The amber dot on a rail row, which says "something under here is off its default". */
    private void paintChangedDots(@Nonnull UICommandBuilder cmd,
                                  @Nonnull List<ConfigCatalog.CategorySummary> categories)
    {
        Map<String, Integer> byCategory = new LinkedHashMap<>();
        for (ConfigCatalog.CategorySummary summary : categories)
            byCategory.put(summary.category().name(), summary.changed());

        for (Row row : rows)
            cmd.set(row.selector() + " #RailDot.Visible",
                    byCategory.getOrDefault(row.category(), 0) > 0);
    }
}
