package me.antir.abilityframework.builtin.ability3.core.slots;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

/**
 * Transient per-entity tap-sequence scratch for {@link SlotActivateInteraction} — how many times the
 * current loadout button has been tapped inside the sequence window, so a double tap can be told
 * apart from two unrelated presses. Deliberately NOT persisted: a half-finished tap sequence has no
 * meaning across a relog, and a stale count that survived a restart would arm something on a single
 * press.
 *
 * <p>Two counts are kept side by side because the two {@code OnSlotTap} sources count different
 * things: {@link #record} returns the FOCUS count — every tap of the button — while
 * {@link #selectCount()} counts only those taps that actually SELECTED the ability. On an
 * already-selected ability a "double tap" is deselect-then-select — two focus taps but only one
 * selection — which is exactly why an arm door normally counts focus taps rather than selections.
 */
public class SlotTapTracker implements Component<EntityStore>
{
    public static ComponentType<EntityStore, SlotTapTracker> getComponentType() {
        return AbilitiesModule.slotTapTrackerType();
    }

    /** Loadout slot the live sequence belongs to; -1 = no sequence. */
    private int slot = -1;
    private long lastTapTick;
    private int focusCount;
    private int selectCount;

    public SlotTapTracker() {}

    /**
     * Records a tap and returns the running FOCUS count. A tap on a different slot, or one that
     * lands outside {@code windowTicks} of the previous, starts a fresh sequence.
     *
     * @param selected whether this tap put the ability INTO the selected state
     */
    public int record(int slot, long tick, long windowTicks, boolean selected)
    {
        if (this.slot != slot || tick - lastTapTick > windowTicks)
        {
            focusCount = 0;
            selectCount = 0;
        }
        this.slot = slot;
        this.lastTapTick = tick;
        if (selected) selectCount++;
        return ++focusCount;
    }

    /** The running count of taps in this sequence that SELECTED the ability. */
    public int selectCount() {
        return selectCount;
    }

    /** Drops any partial sequence — anything that isn't another tap ends it. */
    public void reset()
    {
        slot = -1;
        focusCount = 0;
        selectCount = 0;
    }

    @Override
    public Component<EntityStore> clone()
    {
        SlotTapTracker copy = new SlotTapTracker();
        copy.slot = slot;
        copy.lastTapTick = lastTapTick;
        copy.focusCount = focusCount;
        copy.selectCount = selectCount;
        return copy;
    }
}
