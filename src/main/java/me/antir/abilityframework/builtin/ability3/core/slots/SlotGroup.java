package me.antir.abilityframework.builtin.ability3.core.slots;

import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.builtin.ability3.data.LoadoutBar;

import java.util.List;

/**
 * A content-defined "held-item loadout group": one or more {@link LoadoutBar bars} a held item shows, plus
 * the policy the generic slot systems apply when that item is picked up. The framework owns the slot
 * <i>machinery</i> ({@link SlotActivateInteraction}/{@link SlotCycleInteraction}/{@link SlotHeldSystem});
 * a content plugin describes its concrete groups as {@code SlotGroup}s and registers them with
 * {@link SlotLayoutRegistry} — the framework carries no bar names, item ids or group knowledge of its own.
 *
 * <p>Groups hold bar <i>definitions</i> (name + slot count), not live {@link LoadoutBar} instances: each
 * install mints fresh bars so the same definition can be shared safely across every player's loadout
 * component.
 */
public final class SlotGroup
{
    private static final String[] NO_TAGS = new String[0];

    private final String id;
    private final String[] barNames;
    private final int[] barSlots;
    /** Accepted-tag spellings per bar, parallel to {@link #barNames}; a null/empty entry = an open bar. */
    private final String[][] barTags;
    private final int landingSlot;
    private final boolean rememberLast;
    private final String[] itemIds;
    /** When true, the generic slot systems stay silent for this group (no "Loadout: …" swap chat). */
    private boolean quiet = false;

    /**
     * Open-bar convenience form (no tag filters — every bar accepts any ability). Delegates to the
     * {@code barTags} constructor with no tags.
     *
     * @param id           the group id (also the value {@link SlotLayoutRegistry#groupForItem} returns).
     * @param barNames     the group's bar names in cycle order (what {@link SlotCycleInteraction} steps through).
     * @param barSlots     each bar's slot count, parallel to {@code barNames}.
     * @param landingSlot  the slot to pre-select when the group's landing bar becomes active
     *                     ({@code -1} = clear the highlight, i.e. start unselected).
     * @param rememberLast whether entering this group restores the last bar of it that was active (else it
     *                     always lands on the first present bar).
     * @param itemIds      the held item ids that show this group.
     */
    public SlotGroup(String id, String[] barNames, int[] barSlots, int landingSlot, boolean rememberLast, String... itemIds)
    {
        this(id, barNames, barSlots, null, landingSlot, rememberLast, itemIds);
    }

    /**
     * As {@link #SlotGroup(String, String[], int[], int, boolean, String...)} but with an accepted-tag
     * filter per bar: {@code barTags[i]} are the tag spellings bar {@code i} accepts (interned via
     * {@link Tags}); a null or empty entry (or a null
     * {@code barTags}) leaves that bar open. When present, {@code barTags} must be parallel to
     * {@code barNames}.
     */
    public SlotGroup(String id, String[] barNames, int[] barSlots, String[][] barTags,
                     int landingSlot, boolean rememberLast, String... itemIds)
    {
        if (barNames.length != barSlots.length)
            throw new IllegalArgumentException("barNames/barSlots length mismatch for group " + id);
        if (barTags != null && barTags.length != barNames.length)
            throw new IllegalArgumentException("barNames/barTags length mismatch for group " + id);
        this.id = id;
        this.barNames = barNames;
        this.barSlots = barSlots;
        this.barTags = barTags;
        this.landingSlot = landingSlot;
        this.rememberLast = rememberLast;
        this.itemIds = itemIds;
    }

    public String id() {
        return id;
    }

    public String[] barNames() {
        return barNames;
    }

    public int landingSlot() {
        return landingSlot;
    }

    public boolean rememberLast() {
        return rememberLast;
    }

    /** Whether the generic slot systems suppress swap/select chat for this group (default false). */
    public boolean isQuiet() {
        return quiet;
    }

    /** Fluent opt-in: silence this group's automatic "Loadout: …" swap/select messages. Returns {@code this}. */
    public SlotGroup quiet(boolean quiet)
    {
        this.quiet = quiet;
        return this;
    }

    /** Whether a held item with this asset id shows this group. */
    public boolean showsItem(String itemId)
    {
        for (String id : itemIds)
            if (id.equals(itemId)) return true;
        return false;
    }

    /** Whether this group owns a bar with the given name. */
    public boolean hasBar(String barName)
    {
        for (String name : barNames)
            if (name.equals(barName)) return true;
        return false;
    }

    /** Appends this group's bars as fresh {@link LoadoutBar} instances (for an additive install). */
    void appendBars(List<LoadoutBar> out)
    {
        for (int i = 0; i < barNames.length; i++)
        {
            String[] tags = (barTags != null && barTags[i] != null) ? barTags[i] : NO_TAGS;
            out.add(new LoadoutBar(barNames[i], barSlots[i], tags));
        }
    }
}
