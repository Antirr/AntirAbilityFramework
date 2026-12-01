package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The loadout-change observer seam — the sibling of {@link SlotSync} for {@link AbilityLoadout}:
 * HUD/menu code that mirrors a player's bars registers here instead of re-reading and re-diffing
 * the loadout every frame.
 *
 * <p><b>Why a listener seam and not a queue on the component.</b> The engine's
 * {@code InventoryComponent} buffers container events into a {@code ConcurrentLinkedQueue} because
 * the {@code ItemContainer} is an object it does NOT own and which notifies it from elsewhere; the
 * queue is a thread hand-off. {@link AbilityLoadout} owns all of its state and is only ever mutated
 * on the world thread, so there is nothing to hand off — and a drained queue has exactly one
 * consumer, whereas a loadout change has to reach every open menu, HUD and content listener at once.
 * So: a {@code dirty} flag on the component for detection, one watcher that diffs it, and this
 * seam for fan-out.
 *
 * <p>This is deliberately NOT a trigger. Trigger bits are a scarce, ability-facing resource
 * ({@code TriggerFamily} has 16 left for every downstream project combined) and abilities have no use
 * for "bar 2 slot 3 went from ability 7 to empty" — that detail exists for code that draws the bars.
 * Ability-facing selection edges keep going through {@code SlotHeldSystem}'s OnSelect/OnDeselect/
 * OnUnslotted doors.
 *
 * <p>Listeners are invoked on the world thread from {@code LoadoutSyncSystem}, at most once per
 * entity per tick, and only for entities whose loadout actually changed.
 */
public final class LoadoutSync
{
    /** One bar slot's transition; {@link AbilityLoadout#EMPTY} on either side means un/slotted. */
    public record SlotChange(int barIndex, String barName, int slotIndex, int previousBookSlot, int bookSlot)
    {
        /** The slot went from holding nothing to holding an ability. */
        public boolean slotted() {
            return previousBookSlot == AbilityLoadout.EMPTY && bookSlot != AbilityLoadout.EMPTY;
        }

        /** The slot went from holding an ability to holding nothing. */
        public boolean unslotted() {
            return previousBookSlot != AbilityLoadout.EMPTY && bookSlot == AbilityLoadout.EMPTY;
        }
    }

    /**
     * What changed about one entity's loadout since the watcher last looked. {@code revision} is a
     * monotonic per-entity counter (see {@code LoadoutWatchState}) that a menu can stash and compare
     * against later to ask "did anything change since I last rendered?" without registering a
     * listener — the one place a counter beats the dirty flag, since only the watcher writes it.
     */
    public record Change(int revision,
                         int previousActiveBar, int activeBar, String activeBarName,
                         int previousHighlight, int highlight,
                         boolean layoutChanged,
                         boolean initial,
                         SlotChange[] slotChanges)
    {
        public static final SlotChange[] NO_SLOT_CHANGES = new SlotChange[0];

        /**
         * The FIRST time the watcher saw this entity — the loadout as it arrived from the save, with
         * no deltas to report (every {@code previous} equals its current value and
         * {@link #slotChanges} is empty).
         *
         * <p>It exists because the alternative to reporting it is a silent prime, and a listener that
         * RECONCILES rather than repaints would then never see load-time state: SAO wipes progression
         * off any ability not in its Skills bar, and a save whose bar shrank while the layout installed
         * drops abilities before any tick runs. Repaint-style listeners can treat it as an ordinary
         * change (it describes live state truthfully); reconcilers should act on it.
         *
         * <p>Distinguishable precisely so a relog does NOT read as the player having just re-slotted
         * everything — the reason the deltas are empty rather than "everything appeared".
         */
        public boolean initial() {
            return initial;
        }

        /** The player swapped which bar is active. */
        public boolean activeBarChanged() {
            return previousActiveBar != activeBar;
        }

        /** The selection moved within the active bar (includes selecting/clearing). */
        public boolean highlightChanged() {
            return previousHighlight != highlight;
        }

        public boolean hasSlotChanges() {
            return slotChanges.length > 0;
        }
    }

    /** Notified (on the world thread) after an entity's loadout changed. */
    @FunctionalInterface
    public interface Listener
    {
        void onLoadoutChanged(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                              Ref<EntityStore> entity, AbilityLoadout loadout, Change change);
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private LoadoutSync() {}

    public static void addListener(Listener listener)
    {
        LISTENERS.add(listener);
    }

    public static void removeListener(Listener listener)
    {
        LISTENERS.remove(listener);
    }

    public static boolean hasListeners() {
        return !LISTENERS.isEmpty();
    }

    public static void notifyChanged(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                     Ref<EntityStore> entity, AbilityLoadout loadout, Change change)
    {
        for (Listener listener : LISTENERS)
            listener.onLoadoutChanged(store, commandBuffer, entity, loadout, change);
    }
}
