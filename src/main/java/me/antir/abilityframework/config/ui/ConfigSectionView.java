package me.antir.abilityframework.config.ui;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.ui.Anchor;
import com.hypixel.hytale.server.core.ui.DropdownEntryInfo;
import com.hypixel.hytale.server.core.ui.LocalizableString;
import com.hypixel.hytale.server.core.ui.Value;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import me.antir.abilityframework.config.ConfigEditing;
import me.antir.abilityframework.config.ConfigRoute;
import me.antir.abilityframework.config.ConfigSchema;
import me.antir.abilityframework.config.ConfigSource;
import me.antir.abilityframework.config.ConfigText;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The editing half: one section of one config file, as a list of rows.
 *
 * <p>The rows are rendered from {@link ConfigSchema}, so this class knows nothing about any
 * individual setting: it lays out whatever the section's codec declares, with that field's own
 * documentation under it. Numbers and text get an input box, booleans a toggle, enums and
 * fixed-choice strings a dropdown, number and text lists a comma-separated box, and anything
 * structural (maps, lists of objects) an editable raw-JSON box, so nothing in the file is
 * unreachable from the menu.
 *
 * <h2>The page is stamped once and never re-opened</h2>
 * Every interaction (typing, toggling, resetting one key, saving, restoring defaults, filtering) is
 * answered with an INCREMENTAL update rather than by constructing a fresh page. Re-opening rebuilds
 * the whole document client-side, which throws the field list back to the top; on a long section that
 * reads as the page teleporting away from whatever the operator was editing. Because nothing here
 * re-stamps rows, the bindings written at build time stay valid for the life of the page and only the
 * handful of properties that actually moved are ever sent.
 *
 * <h2>Where the edited text lives</h2>
 * Each input reports its value on {@code ValueChanged}, so the server always holds the current text of
 * every box and a save needs no capture list. An edit is only RECORDED when it differs from the saved
 * value, which is not an optimisation: writing a value back into a box (after a save, a reset or a
 * discard) makes the client echo it straight back as a {@code ValueChanged}, and without the
 * comparison every save would instantly re-dirty the page it had just cleaned.
 */
public final class ConfigSectionView
{
    /** What the view cannot do for itself: send a diff, and change page. */
    public interface Host
    {
        void send(@Nonnull UICommandBuilder cmd);

        void openSection(@Nonnull ConfigRoute route);

        void back();
    }

    /**
     * Row geometry. A text row is SIZED TO ITS DOCUMENTATION rather than authored at one height:
     * config help text runs from a dozen characters to nearly five hundred, and a Label does not clip
     * to its anchor, so the long ones simply drew out of the bottom of their row and over the next one.
     *
     * <p>The JSON row keeps a fixed height: its documentation sits in a narrow column beside a
     * multi-line editor that needs the room more.
     */
    private static final int ROW_DOC_TOP = 48;      // where #RowDoc starts inside the card
    private static final int ROW_DOC_LINE = 15;     // rendered line height at FontSize 11
    private static final int ROW_BOTTOM_PAD = 8;    // #RowDoc's bottom inset
    private static final int ROW_GAP = 8;           // spacer under each card, authored in the fragment
    private static final int ROW_MIN_CARD = 80;     // never shorter than name + type + one control
    private static final int ROW_MAX_DOC_LINES = 8;
    private static final int ROW_JSON_CARD_HEIGHT = 222;

    /** Roughly what the two lines of the toolbar's status label hold. */
    private static final int STATUS_CHARS = 170;

    @Nonnull private final UUID viewer;
    @Nonnull private final ConfigSource<?> source;
    /** Dotted path into the source's codec; empty means the root's own loose fields. */
    @Nonnull private final String path;
    @Nonnull private final ConfigSkin skin;
    @Nonnull private final Host host;

    /** The rows this page rendered, in order. The index into this IS the selector index. */
    @Nonnull private List<ConfigSchema.Field> fields = List.of();

    /**
     * Edited-but-unsaved text per row index, for every control kind, booleans included (a toggle
     * stores {@code "true"} / {@code "false"}). One dirty model rather than one per input type, so
     * "is this page dirty" and "what does a save send" are the same question.
     */
    @Nonnull private final Map<Integer, String> pending = new LinkedHashMap<>();

    /** The section as it stands on disk, and as the code declares it. Re-read after every write. */
    @Nullable private BsonDocument saved;
    @Nullable private BsonDocument fresh;

    @Nonnull private String filter = "";

    public ConfigSectionView(@Nonnull UUID viewer, @Nonnull ConfigSource<?> source, @Nonnull String path,
                             @Nonnull ConfigSkin skin, @Nonnull Host host)
    {
        this.viewer = viewer;
        this.source = source;
        this.path = path;
        this.skin = skin;
        this.host = host;
    }

    @Nonnull
    public String title()
    {
        if (path.isEmpty()) return "Settings  ·  " + source.rootTitle();
        String[] parts = path.split("\\.");
        return "Settings  ·  " + ConfigText.pretty(parts[parts.length - 1]);
    }

    @Nonnull
    public String subtitle()
    {
        return path.isEmpty() ? source.fileName() : source.fileName() + "  ·  " + path;
    }

    // ======================== BUILD ========================
    public void build(@Nonnull UICommandBuilder cmd, @Nonnull UIEventBuilder evt)
    {
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#BackButton",
                EventData.of("Action", "back"), false);

        if (!ConfigEditing.canEdit(viewer, source))
        {
            setStatus(cmd, "You do not have the '" + source.permission() + "' permission.", true);
            hideControls(cmd);
            return;
        }

        BuilderCodec<?> codec = ConfigSchema.resolve(source.codec(), path);
        if (codec == null)
        {
            setStatus(cmd, "Unknown config section '" + path + "'.", true);
            hideControls(cmd);
            return;
        }

        if (!refreshDocuments())
        {
            setStatus(cmd, "The " + source.displayName() + " config is not loaded yet.", true);
            hideControls(cmd);
            return;
        }

        cmd.set("#SectionDoc.Text", path.isEmpty()
                ? source.rootDocumentation()
                : ConfigSchema.sectionDocumentation(source.codec(), path));
        setStatus(cmd, "", false);

        // Only NESTED sections get the strip. At the root every section already has its own tile on
        // the group page, so listing them again here would be the same grid twice over.
        if (!path.isEmpty()) renderSubSections(cmd, evt, codec);

        fields = ConfigSchema.leafFieldsOf(codec);
        for (int i = 0; i < fields.size(); i++) renderRow(cmd, evt, i, fields.get(i));

        if (fields.isEmpty())
        {
            cmd.set("#FieldsEmpty.Visible", true);
            cmd.set("#FieldScroll.Visible", false);
            cmd.set("#ActionBar.Visible", false);
        }

        evt.addEventBinding(CustomUIEventBindingType.ValueChanged, "#SearchField",
                EventData.of("Action", "search").append("@Value", "#SearchField.Value"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#SaveButton",
                EventData.of("Action", "save"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#DefaultsButton",
                EventData.of("Action", "defaults"), false);
        evt.addEventBinding(CustomUIEventBindingType.Activating, "#DiscardButton",
                EventData.of("Action", "discard"), false);

        paintDirty(cmd);
    }

    /** Everything an operator without permission, or a bad path, must not be shown. */
    private static void hideControls(@Nonnull UICommandBuilder cmd)
    {
        // The header goes with the list: a "Settings" heading over nothing reads as an empty section
        // rather than as a refusal.
        cmd.set("#FieldScroll.Visible", false);
        cmd.set("#FieldsHeader.Visible", false);
        cmd.set("#ActionBar.Visible", false);
        cmd.set("#SearchField.Visible", false);
        cmd.set("#SubSectionRow.Visible", false);
    }

    private void renderSubSections(@Nonnull UICommandBuilder cmd, @Nonnull UIEventBuilder evt,
                                   @Nonnull BuilderCodec<?> codec)
    {
        List<ConfigSchema.Field> sections = ConfigSchema.sectionsOf(codec);
        if (sections.isEmpty()) return;

        BsonDocument current = saved != null ? saved : new BsonDocument();
        BsonDocument defaults = fresh != null ? fresh : new BsonDocument();

        cmd.set("#SubSectionRow.Visible", true);
        for (int i = 0; i < sections.size(); i++)
        {
            ConfigSchema.Field section = sections.get(i);
            if (section.section() == null) continue;

            String childPath = path.isEmpty() ? section.key() : path + "." + section.key();
            cmd.append("#SubSectionList", skin.cardUi());
            String p = "#SubSectionList[" + i + "]";

            cmd.set(p + " #CardName.Text", section.displayName());
            cmd.set(p + " #CardCount.Text",
                    ConfigText.count(ConfigSchema.leafFieldsOf(section.section()).size(), 0));
            ConfigCards.paintDoc(cmd, skin, p, section.documentation());
            // Nested tiles inherit their parent's dressing, so a sub-section reads as belonging to the
            // tile the operator clicked to get here.
            ConfigCards.paintArt(cmd, p, source.decor().icon(childPath), source.decor().accent(childPath));
            ConfigCards.paintBadge(cmd, p,
                    ConfigEditing.changedCount(current.get(section.key()), defaults.get(section.key())));

            evt.addEventBinding(CustomUIEventBindingType.Activating, p + " #CardButton",
                    EventData.of("Action", "cfg:" + ConfigRoute.encode(source, childPath)), false);
        }
    }

    /** Which control a field gets. Everything else about a row is identical between the two fragments. */
    private enum Input { TEXT, DROPDOWN, TOGGLE, JSON }

    @Nonnull
    private Input inputFor(@Nonnull ConfigSchema.Field field)
    {
        if (field.kind() == ConfigSchema.Kind.BOOLEAN) return Input.TOGGLE;
        if (ConfigSchema.choicesFor(source, path, field) != null) return Input.DROPDOWN;
        return field.kind() == ConfigSchema.Kind.JSON ? Input.JSON : Input.TEXT;
    }

    private void renderRow(@Nonnull UICommandBuilder cmd, @Nonnull UIEventBuilder evt, int index,
                           @Nonnull ConfigSchema.Field field)
    {
        Input input = inputFor(field);
        cmd.append("#FieldList", input == Input.JSON ? skin.rowJsonUi() : skin.rowUi());

        String p = row(index);
        applyRowGeometry(cmd, index, true);
        // Alternating fill: the stripe is what keeps a long list of settings scannable, and it has to
        // be opaque now that rows are different heights and no longer read as one even block.
        cmd.set(p + " #RowCard.Background", index % 2 == 0 ? ConfigPalette.ROW_EVEN : ConfigPalette.ROW_ODD);
        cmd.set(p + " #RowName.Text", field.displayName());
        cmd.set(p + " #RowType.Text", typeHint(field));
        cmd.set(p + " #RowDoc.Text", field.documentation() != null ? field.documentation() : "");

        String current = savedText(index);

        switch (input)
        {
            case DROPDOWN ->
            {
                List<String> choices = ConfigSchema.choicesFor(source, path, field);
                List<DropdownEntryInfo> entries = new ArrayList<>();
                if (choices != null)
                    for (String option : choices)
                        entries.add(new DropdownEntryInfo(LocalizableString.fromString(option), option));
                cmd.set(p + " #RowDrop.Entries", entries);
                if (!current.isEmpty()) cmd.set(p + " #RowDrop.Value", current);
                cmd.set(p + " #RowDrop.Visible", true);
                cmd.set(p + " #RowInput.Visible", false);
                evt.addEventBinding(CustomUIEventBindingType.ValueChanged, p + " #RowDrop",
                        EventData.of("Action", "edit:" + index).append("@Value", p + " #RowDrop.Value"), false);
            }
            case TOGGLE ->
            {
                // A boolean has no text box to read back, so the click carries no value: the server
                // flips whatever it is holding for that row and repaints just that button.
                paintToggle(cmd, p, "true".equalsIgnoreCase(current));
                cmd.set(p + " #RowToggle.Visible", true);
                cmd.set(p + " #RowInput.Visible", false);
                evt.addEventBinding(CustomUIEventBindingType.Activating, p + " #RowToggle",
                        EventData.of("Action", "toggle:" + index), false);
            }
            case TEXT, JSON ->
            {
                cmd.set(p + " #RowInput.Value", current);
                EventData report = EventData.of("Action", "edit:" + index).append("@Value", p + " #RowInput.Value");
                evt.addEventBinding(CustomUIEventBindingType.ValueChanged, p + " #RowInput", report, false);
                // FocusLost is belt and braces on a TEXT row: whichever of the two the client actually
                // raises for a typed box, the server has the text before the operator can reach Save,
                // and a duplicate report costs nothing because an unchanged value is dropped by the
                // same comparison that kills the write-back echo.
                //
                // A JSON row MUST NOT have it. Its #RowInput is a MultilineTextField, which has no
                // FocusLost at all, and an event binding the client cannot resolve is not ignored: it
                // DISCONNECTS the player mid-page. So the fallback that is free on one template is
                // fatal on the other, and the binding has to follow the element rather than the case
                // label the two kinds happen to share.
                if (input == Input.TEXT)
                    evt.addEventBinding(CustomUIEventBindingType.FocusLost, p + " #RowInput", report, false);
            }
        }

        evt.addEventBinding(CustomUIEventBindingType.Activating, p + " #RowReset",
                EventData.of("Action", "reset:" + index), false);

        paintRowState(cmd, index);
    }

    @Nonnull
    private static String row(int index) {
        return "#FieldList[" + index + "]";
    }

    /** How tall row {@code index}'s card has to be for its documentation to fit inside it. */
    private int cardHeight(int index)
    {
        if (inputFor(fields.get(index)) == Input.JSON) return ROW_JSON_CARD_HEIGHT;

        String doc = fields.get(index).documentation();
        int perLine = Math.max(40, skin.rowDocCharsPerLine());
        int lines = doc == null || doc.isEmpty()
                ? 1
                : Math.clamp((doc.length() + perLine - 1) / perLine, 1, ROW_MAX_DOC_LINES);
        return Math.max(ROW_MIN_CARD, ROW_DOC_TOP + lines * ROW_DOC_LINE + ROW_BOTTOM_PAD);
    }

    /**
     * Sizes one row, or collapses it to nothing when the filter has hidden it.
     *
     * <p>Both the wrapper and the card inside it are written. The wrapper is what the list flows on,
     * but the card is absolutely anchored within it: a wrapper collapsed to zero with a full-height
     * card still inside would draw that card straight over the next row.
     */
    private void applyRowGeometry(@Nonnull UICommandBuilder cmd, int index, boolean show)
    {
        int card = show ? cardHeight(index) : 0;

        Anchor wrapper = new Anchor();
        wrapper.setHorizontal(Value.of(0));
        wrapper.setHeight(Value.of(show ? card + ROW_GAP : 0));
        cmd.setObject(row(index) + ".Anchor", wrapper);

        Anchor inner = new Anchor();
        inner.setLeft(Value.of(0));
        inner.setTop(Value.of(0));
        inner.setRight(Value.of(0));
        inner.setHeight(Value.of(card));
        cmd.setObject(row(index) + " #RowCard.Anchor", inner);
    }

    private static void paintToggle(@Nonnull UICommandBuilder cmd, @Nonnull String rowSelector, boolean on)
    {
        String colour = on ? ConfigPalette.TOGGLE_ON : ConfigPalette.TOGGLE_OFF;
        cmd.set(rowSelector + " #RowToggle.Text", on ? "TRUE" : "FALSE");
        cmd.set(rowSelector + " #RowToggle.Style.Default.LabelStyle.TextColor", colour);
        cmd.set(rowSelector + " #RowToggle.Style.Hovered.LabelStyle.TextColor", colour);
        cmd.set(rowSelector + " #RowToggle.Style.Pressed.LabelStyle.TextColor", colour);
    }

    @Nonnull
    private static String typeHint(@Nonnull ConfigSchema.Field field)
    {
        return switch (field.kind())
        {
            case NUMBER_ARRAY -> "number list  ·  comma-separated";
            case STRING_ARRAY -> "text list  ·  comma-separated";
            case JSON -> "raw json";
            default -> field.kind().human();
        };
    }

    // ======================== STATE ========================
    /** Re-reads the section as saved and as defaulted. @return whether the config is loaded at all. */
    private boolean refreshDocuments()
    {
        BsonDocument snapshot = source.snapshot();
        if (snapshot == null)
        {
            saved = null;
            fresh = null;
            return false;
        }

        saved = ConfigEditing.section(snapshot, path);
        fresh = ConfigEditing.section(source.defaults(), path);
        return true;
    }

    /** The value row {@code index} currently holds on disk, as the box would show it. */
    @Nonnull
    private String savedText(int index)
    {
        if (saved == null || index < 0 || index >= fields.size()) return "";
        ConfigSchema.Field field = fields.get(index);
        return ConfigEditing.display(saved.get(field.key()), field.kind());
    }

    /** The value the operator is looking at: their edit if there is one, otherwise what is on disk. */
    @Nonnull
    private String currentText(int index)
    {
        String edited = pending.get(index);
        return edited != null ? edited : savedText(index);
    }

    private boolean isDefault(int index)
    {
        if (saved == null || fresh == null) return true;
        return ConfigEditing.isDefault(saved, fresh, fields.get(index).key());
    }

    /** Records an edit, or forgets it when the text is back to what is saved. */
    private void record(int index, @Nonnull String text)
    {
        if (text.equals(savedText(index))) pending.remove(index);
        else pending.put(index, text);
    }

    // ======================== PAINTING ========================
    /** The state chip, the edge stripe and whether the row's Reset is worth offering. */
    private void paintRowState(@Nonnull UICommandBuilder cmd, int index)
    {
        String p = row(index);
        boolean edited = pending.containsKey(index);
        boolean isDefault = isDefault(index);

        String label = edited ? "unsaved" : (isDefault ? "default" : "changed");
        String colour = edited ? ConfigPalette.PENDING : (isDefault ? ConfigPalette.DIM : ConfigPalette.ACCENT);

        cmd.set(p + " #RowStatus.Text", label);
        cmd.set(p + " #RowStatus.Style.TextColor", colour);
        cmd.set(p + " #RowAccent.Background", edited || !isDefault ? colour : ConfigPalette.TRANSPARENT);
        // Nothing to put back when the value already IS the default.
        cmd.set(p + " #RowReset.Visible", !isDefault || edited);
    }

    /** Rewrites a row's control from {@link #currentText}, for a save, a reset or a discard. */
    private void paintRowValue(@Nonnull UICommandBuilder cmd, int index)
    {
        String p = row(index);
        String current = currentText(index);
        switch (inputFor(fields.get(index)))
        {
            case DROPDOWN -> { if (!current.isEmpty()) cmd.set(p + " #RowDrop.Value", current); }
            case TOGGLE -> paintToggle(cmd, p, "true".equalsIgnoreCase(current));
            case TEXT, JSON -> cmd.set(p + " #RowInput.Value", current);
        }
    }

    /** The action bar's read on the page: how many rows are edited, and whether Save has work to do. */
    private void paintDirty(@Nonnull UICommandBuilder cmd)
    {
        int edits = pending.size();
        int changed = 0;
        for (int i = 0; i < fields.size(); i++) if (!isDefault(i)) changed++;

        String summary = edits > 0
                ? edits + (edits == 1 ? " unsaved edit" : " unsaved edits") + "  ·  press Save to apply"
                : (changed > 0 ? changed + " of " + fields.size() + " settings differ from their defaults"
                               : "Every setting in this section is at its default.");

        cmd.set("#DirtyText.Text", summary);
        cmd.set("#DirtyText.Style.TextColor", edits > 0 ? ConfigPalette.PENDING : ConfigPalette.DIM);
        cmd.set("#DiscardButton.Visible", edits > 0);
    }

    private void setStatus(@Nonnull UICommandBuilder cmd, @Nonnull String text, boolean error)
    {
        // Capped because the codec's own rejection message ends up here, and those are as long as the
        // validator's author felt like: an uncapped one draws across the toolbar and over the tiles.
        cmd.set("#StatusText.Text", ConfigText.ellipsise(text, STATUS_CHARS));
        cmd.set("#StatusText.Style.TextColor", text.isEmpty()
                ? ConfigPalette.MUTED
                : (error ? ConfigPalette.ERROR : ConfigPalette.OK));
    }

    /**
     * Shows only the rows matching the filter.
     *
     * <p>Both the visibility flag AND the row's anchor are written: a hidden row that kept its
     * authored height would leave the list full of gaps, and collapsing it to nothing is what makes a
     * filter read as a shorter list rather than a sparser one.
     */
    private void applyFilter(@Nonnull UICommandBuilder cmd)
    {
        String needle = filter.trim().toLowerCase(Locale.ROOT);
        int matches = 0;

        for (int i = 0; i < fields.size(); i++)
        {
            boolean show = needle.isEmpty() || matches(fields.get(i), needle);
            if (show) matches++;

            cmd.set(row(i) + ".Visible", show);
            applyRowGeometry(cmd, i, show);
        }

        boolean empty = matches == 0 && !fields.isEmpty();
        cmd.set("#FieldsNoMatch.Visible", empty);
        if (empty) cmd.set("#FieldsNoMatch.Text",
                "No setting in this section matches '" + filter.trim() + "'.");
    }

    private static boolean matches(@Nonnull ConfigSchema.Field field, @Nonnull String needle)
    {
        if (field.key().toLowerCase(Locale.ROOT).contains(needle)) return true;
        if (field.displayName().toLowerCase(Locale.ROOT).contains(needle)) return true;
        String doc = field.documentation();
        return doc != null && doc.toLowerCase(Locale.ROOT).contains(needle);
    }

    // ======================== EVENTS ========================
    /** @return whether the action belonged to this view */
    public boolean handle(@Nonnull String action, @Nullable String value)
    {
        // Opening another section IS a different page, so this is the only navigation that rebuilds.
        if (action.startsWith("cfg:"))
        {
            ConfigRoute route = ConfigRoute.decode(action.substring(4));
            if (route != null) host.openSection(route);
            return true;
        }

        if (action.equals("back"))
        {
            host.back();
            return true;
        }

        if (!ConfigEditing.canEdit(viewer, source)) return false;

        if (action.startsWith("edit:")) { edit(index(action, 5), value); return true; }
        if (action.startsWith("toggle:")) { toggle(index(action, 7)); return true; }
        if (action.startsWith("reset:")) { reset(index(action, 6)); return true; }

        switch (action)
        {
            case "search" -> search(value);
            case "save" -> save();
            case "defaults" -> restoreDefaults();
            case "discard" -> discard();
            default -> { return false; }
        }
        return true;
    }

    private static int index(@Nonnull String action, int prefixLength)
    {
        try
        {
            return Integer.parseInt(action.substring(prefixLength));
        }
        catch (NumberFormatException e)
        {
            return -1;
        }
    }

    private boolean valid(int index) {
        return index >= 0 && index < fields.size();
    }

    /** A box reported new text. Only the row's chip moves, never the box, which the operator is in. */
    private void edit(int index, @Nullable String text)
    {
        if (!valid(index) || text == null) return;

        boolean wasDirty = pending.containsKey(index);
        record(index, text);
        // The chip only says dirty-or-not and the summary only counts, so a keystroke inside an
        // already-dirty box, and the echo of a value this page wrote itself, cost no packet at all.
        if (wasDirty == pending.containsKey(index)) return;

        UICommandBuilder cmd = new UICommandBuilder();
        paintRowState(cmd, index);
        paintDirty(cmd);
        host.send(cmd);
    }

    /** Flips one boolean row and repaints only its button and chip. */
    private void toggle(int index)
    {
        if (!valid(index)) return;

        record(index, String.valueOf(!"true".equalsIgnoreCase(currentText(index))));

        UICommandBuilder cmd = new UICommandBuilder();
        paintRowValue(cmd, index);
        paintRowState(cmd, index);
        paintDirty(cmd);
        host.send(cmd);
    }

    private void search(@Nullable String text)
    {
        filter = text != null ? text : "";

        UICommandBuilder cmd = new UICommandBuilder();
        applyFilter(cmd);
        host.send(cmd);
    }

    /** Puts ONE key back to its coded default and saves. The rest of the section is left alone. */
    private void reset(int index)
    {
        if (!valid(index)) return;

        BsonDocument root = source.snapshot();
        if (root == null) return;

        ConfigSchema.Field field = fields.get(index);
        BsonDocument target = ConfigEditing.section(root, path);
        BsonValue value = ConfigEditing.section(source.defaults(), path).get(field.key());
        if (value != null) target.put(field.key(), value);
        else target.remove(field.key());

        String error = source.applyAndSave(root, viewer);
        pending.remove(index);
        refreshDocuments();

        UICommandBuilder cmd = new UICommandBuilder();
        paintRowValue(cmd, index);
        paintRowState(cmd, index);
        paintDirty(cmd);
        setStatus(cmd, error != null ? error : field.displayName() + " is back to its default.", error != null);
        host.send(cmd);
    }

    private void save()
    {
        if (pending.isEmpty())
        {
            UICommandBuilder cmd = new UICommandBuilder();
            setStatus(cmd, "Nothing to save.", false);
            host.send(cmd);
            return;
        }

        Map<String, String> edits = new HashMap<>();
        for (Map.Entry<Integer, String> entry : pending.entrySet())
        {
            int index = entry.getKey();
            if (valid(index)) edits.put(fields.get(index).key(), entry.getValue());
        }

        int count = edits.size();
        String error = ConfigEditing.applyAndSave(source, path, edits, viewer);
        // A rejected save keeps the edits: the operator has to be able to see and correct the value
        // the codec refused, and clearing the boxes would take that away along with the rest of it.
        if (error == null) pending.clear();

        repaintAll(error != null ? error
                : count + (count == 1 ? " setting" : " settings") + " saved and live.", error != null);
    }

    private void restoreDefaults()
    {
        BuilderCodec<?> codec = ConfigSchema.resolve(source.codec(), path);
        BsonDocument root = source.snapshot();
        if (codec == null || root == null) return;

        // Only the keys THIS page shows are reset. Nested sections keep their current values: they
        // have their own page and their own button, and a root page must not silently reset the file.
        BsonDocument freshSection = ConfigEditing.section(source.defaults(), path);
        BsonDocument target = ConfigEditing.section(root, path);
        for (ConfigSchema.Field field : ConfigSchema.leafFieldsOf(codec))
        {
            BsonValue value = freshSection.get(field.key());
            if (value != null) target.put(field.key(), value);
            else target.remove(field.key());
        }

        String error = source.applyAndSave(root, viewer);
        if (error == null) pending.clear();
        repaintAll(error != null ? error : "Restored this section to its defaults.", error != null);
    }

    private void discard()
    {
        if (pending.isEmpty()) return;
        pending.clear();
        repaintAll("Edits discarded.", false);
    }

    /**
     * Rewrites every row's value and chip from the config as it now stands, in place.
     *
     * <p>This is the whole point of the page: the same information a re-open would have shown, sent as
     * a diff instead of a new document, so the list stays exactly where the operator left it.
     */
    private void repaintAll(@Nonnull String status, boolean error)
    {
        refreshDocuments();

        UICommandBuilder cmd = new UICommandBuilder();
        for (int i = 0; i < fields.size(); i++)
        {
            paintRowValue(cmd, i);
            paintRowState(cmd, i);
        }
        paintDirty(cmd);
        setStatus(cmd, status, error);
        host.send(cmd);
    }
}
