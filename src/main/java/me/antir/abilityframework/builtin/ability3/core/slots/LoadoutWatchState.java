package me.antir.abilityframework.builtin.ability3.core.slots;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.core.dispatch.LoadoutSync;
import me.antir.abilityframework.builtin.ability3.data.LoadoutBar;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Transient per-entity snapshot for the loadout watcher ({@link LoadoutSyncSystem}): the bar names,
 * bar contents, active bar and highlight as of the last pass, plus a monotonic {@code revision}.
 *
 * <p>The snapshot is what turns {@link AbilityLoadout}'s "something changed" dirty flag into the
 * old&rarr;new detail {@link LoadoutSync} listeners actually want. Splitting it this way is
 * deliberate: recording change entries at the mutation sites would put an unbounded, save-visible
 * buffer on a persisted component, and would miss any write that reached a bar without going through
 * {@link AbilityLoadout}. The flag is the cheap airtight detector; this is the expensive-but-rare
 * explainer, and it only runs on the ticks the flag is set.
 *
 * <p>Bars are matched BY NAME across passes, not by index, so a bar appended or removed mid-session
 * (a domain-granted {@code pushBar} kit) doesn't report every slot of every bar after it as changed.
 *
 * <p>Lazily attached, never persisted: after a relog the first pass primes the snapshot and reports
 * an {@link LoadoutSync.Change#initial() initial} change carrying NO deltas, so a restored loadout
 * doesn't read as "the player just re-slotted everything" while reconcilers still get their one look
 * at what came off the save.
 */
public final class LoadoutWatchState implements Component<EntityStore>
{
    private static ComponentType<EntityStore, LoadoutWatchState> TYPE;

    private static final String[] NO_NAMES = new String[0];
    private static final int[][] NO_SLOTS = new int[0][];
    /** {@link LoadoutSync.SlotChange#barIndex()} for a slot reported empty because its BAR went away. */
    public static final int BAR_REMOVED = -1;

    /** False until the first pass has snapshotted; keeps a relog from reporting a full re-slot. */
    private boolean primed;
    /** Bumped once per reported change — the poll-friendly handle for menus (see {@link LoadoutSync.Change}). */
    private int revision;

    private String[] barNames = NO_NAMES;
    private int[][] barSlots = NO_SLOTS;
    private int activeBar = -1;
    private int highlight = AbilityLoadout.EMPTY;

    public static void setComponentType(ComponentType<EntityStore, LoadoutWatchState> type) {
        TYPE = type;
    }

    public static ComponentType<EntityStore, LoadoutWatchState> getComponentType() {
        return TYPE;
    }

    /** The current revision — compare against a stashed one to poll for changes without a listener. */
    public int revision() {
        return revision;
    }

    /**
     * Diffs {@code loadout} against the snapshot and re-takes it.
     *
     * @return the change to publish — {@link LoadoutSync.Change#initial() initial} on the first pass
     *         — or null when nothing observable differed (a dirty flag set by a write that changed
     *         no value).
     */
    @Nullable
    public LoadoutSync.Change sync(AbilityLoadout loadout)
    {
        int barCount = loadout.barCountOrZero();
        String[] names = barCount > 0 ? new String[barCount] : NO_NAMES;
        int[][] slots = barCount > 0 ? new int[barCount][] : NO_SLOTS;
        for (int i = 0; i < barCount; i++)
        {
            LoadoutBar bar = loadout.barOrNull(i);
            names[i] = bar.name();
            int[] contents = new int[bar.capacity()];
            for (int s = 0; s < contents.length; s++)
                contents[s] = bar.slot(s);

            slots[i] = contents;
        }
        int nowActive = loadout.activeBarIndex();
        int nowHighlight = loadout.highlightOrEmpty();

        if (!primed)
        {
            primed = true;
            snapshot(names, slots, nowActive, nowHighlight);
            // Reported, not swallowed — but flagged initial, with no deltas, so a repaint listener
            // just repaints and a reconciler gets its one look at what came off the save.
            return new LoadoutSync.Change(++revision,
                nowActive, nowActive, nowActive >= 0 && nowActive < names.length ? names[nowActive] : "",
                nowHighlight, nowHighlight,
                false, true, LoadoutSync.Change.NO_SLOT_CHANGES);
        }

        boolean layoutChanged = !sameNames(names);
        List<LoadoutSync.SlotChange> changes = collectSlotChanges(names, slots);
        boolean changed = layoutChanged
            || nowActive != activeBar
            || nowHighlight != highlight
            || !changes.isEmpty();

        LoadoutSync.Change change = null;
        if (changed)
        {
            change = new LoadoutSync.Change(++revision,
                activeBar, nowActive, nowActive >= 0 && nowActive < names.length ? names[nowActive] : "",
                highlight, nowHighlight,
                layoutChanged, false,
                changes.isEmpty() ? LoadoutSync.Change.NO_SLOT_CHANGES
                                  : changes.toArray(LoadoutSync.Change.NO_SLOT_CHANGES));
        }
        snapshot(names, slots, nowActive, nowHighlight);
        return change;
    }

    /**
     * Per-slot transitions between the snapshot and {@code names}/{@code slots}, matching bars by name:
     * a bar present in both reports only the slots that differ, a NEW bar reports its filled slots as
     * freshly slotted, and a REMOVED bar reports its filled slots as unslotted under
     * {@link #BAR_REMOVED}.
     */
    private List<LoadoutSync.SlotChange> collectSlotChanges(String[] names, int[][] slots)
    {
        List<LoadoutSync.SlotChange> changes = new ArrayList<>(0);
        for (int i = 0; i < names.length; i++)
        {
            int was = indexOfSnapshotBar(names[i]);
            int[] now = slots[i];
            int[] before = was >= 0 ? barSlots[was] : null;
            for (int s = 0; s < now.length; s++)
            {
                int previous = before != null && s < before.length ? before[s] : AbilityLoadout.EMPTY;
                if (previous != now[s])
                    changes.add(new LoadoutSync.SlotChange(i, names[i], s, previous, now[s]));
            }
            // A shrink drops the tail beyond the new capacity — those abilities left the bar.
            if (before != null)
            {
                for (int s = now.length; s < before.length; s++)
                    if (before[s] != AbilityLoadout.EMPTY)
                        changes.add(new LoadoutSync.SlotChange(i, names[i], s, before[s], AbilityLoadout.EMPTY));
            }
        }
        for (int i = 0; i < barNames.length; i++)
        {
            if (indexOfBar(names, barNames[i]) >= 0) continue;
            int[] before = barSlots[i];
            for (int s = 0; s < before.length; s++)
                if (before[s] != AbilityLoadout.EMPTY)
                    changes.add(new LoadoutSync.SlotChange(BAR_REMOVED, barNames[i], s, before[s], AbilityLoadout.EMPTY));
        }
        return changes;
    }

    private void snapshot(String[] names, int[][] slots, int active, int highlightSlot)
    {
        barNames = names;
        barSlots = slots;
        activeBar = active;
        highlight = highlightSlot;
    }

    private boolean sameNames(String[] names)
    {
        if (names.length != barNames.length) return false;
        for (int i = 0; i < names.length; i++)
            if (!names[i].equals(barNames[i])) return false;

        return true;
    }

    private int indexOfSnapshotBar(String name) {
        return indexOfBar(barNames, name);
    }

    private static int indexOfBar(String[] names, String name)
    {
        for (int i = 0; i < names.length; i++)
            if (names[i].equals(name)) return i;

        return -1;
    }

    @Override
    public Component<EntityStore> clone()
    {
        LoadoutWatchState copy = new LoadoutWatchState();
        copy.primed = primed;
        copy.revision = revision;
        copy.activeBar = activeBar;
        copy.highlight = highlight;
        copy.barNames = barNames.clone();
        copy.barSlots = new int[barSlots.length][];
        for (int i = 0; i < barSlots.length; i++)
            copy.barSlots[i] = barSlots[i].clone();

        return copy;
    }
}
