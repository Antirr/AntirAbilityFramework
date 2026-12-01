package me.antir.abilityframework.builtin.ability3.core.slots;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * Transient per-player scratch for the held-item loadout watcher ({@link SlotHeldSystem}): the group of
 * the slot item last synced (so the watcher only acts on a change), and the remembered bar of a
 * {@link SlotGroup#rememberLast remember-last} group, so switching away and back returns to whichever bar
 * of it was active. Lazily attached, not persisted (relog re-derives on the first held-item read).
 */
public final class SlotHeldState implements Component<EntityStore>
{
    private static ComponentType<EntityStore, SlotHeldState> TYPE;

    /** {@link #lastSelectedBookSlot} before the first watcher pass — relog fires OnSelect for a persisted selection. */
    public static final int SELECTION_UNKNOWN = Integer.MIN_VALUE;

    /** The group last synced onto the active bar ({@code ""} = not holding a slot item). */
    private String lastGroup = "";
    /** Remembered bar index of the remember-last group, restored when that group's item is re-held. */
    private int lastRememberedBar = -1;
    /** Book slot behind the active bar's selection last seen by the watcher (-1 = none) — the
     *  OnSelect/OnDeselect edge detector's memory. */
    private int lastSelectedBookSlot = SELECTION_UNKNOWN;
    /**
     * Bit per book slot that was in SOME bar last pass — the OnUnslotted edge detector's memory.
     * {@link #slottedKnown} keeps the first pass from reading as "everything was just unslotted":
     * a relog would otherwise tear down every stance the player legitimately had running.
     */
    private long lastSlottedMask;
    private boolean slottedKnown;

    public static void setComponentType(ComponentType<EntityStore, SlotHeldState> type) {
        TYPE = type;
    }

    public static ComponentType<EntityStore, SlotHeldState> getComponentType() {
        return TYPE;
    }

    public String lastGroup() {
        return lastGroup;
    }

    public void setLastGroup(String group) {
        lastGroup = group != null ? group : "";
    }

    public int lastRememberedBar() {
        return lastRememberedBar;
    }

    public void setLastRememberedBar(int barIndex) {
        lastRememberedBar = barIndex;
    }

    public int lastSelectedBookSlot() {
        return lastSelectedBookSlot;
    }

    public void setLastSelectedBookSlot(int bookSlot) {
        lastSelectedBookSlot = bookSlot;
    }

    public long lastSlottedMask() {
        return lastSlottedMask;
    }

    /** True once a first observation has been recorded, so a drop is a real edge and not priming. */
    public boolean slottedKnown() {
        return slottedKnown;
    }

    public void setLastSlottedMask(long mask)
    {
        lastSlottedMask = mask;
        slottedKnown = true;
    }

    @Override
    public Component<EntityStore> clone()
    {
        SlotHeldState copy = new SlotHeldState();
        copy.lastGroup = lastGroup;
        copy.lastRememberedBar = lastRememberedBar;
        copy.lastSelectedBookSlot = lastSelectedBookSlot;
        copy.lastSlottedMask = lastSlottedMask;
        copy.slottedKnown = slottedKnown;
        return copy;
    }
}
