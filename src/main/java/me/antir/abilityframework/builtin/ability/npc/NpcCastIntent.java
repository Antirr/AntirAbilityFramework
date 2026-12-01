package me.antir.abilityframework.builtin.ability.npc;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;

import java.util.ArrayList;
import java.util.List;

/**
 * One casting NPC's mailbox: queued grants/equips/unlocks/mods and the press it is currently making.
 *
 * <ul>
 * <li>Written by role actions and CAE combat actions, drained by {@link NpcCastIntentSystem} on the
 *     command-buffer path; neither writer can act directly (role instructions run outside a tick, a
 *     combat action's buffer has not flushed).</li>
 * <li>A session is a held button, refreshed every tick like a player's interaction, so charge ladders
 *     cross tiers and run {@code Do} blocks exactly as for a player. A tap is a press whose input is
 *     already up.</li>
 * <li>Not persisted: a half-held press must not survive a relog.</li>
 * </ul>
 */
public final class NpcCastIntent implements Component<EntityStore>
{
    public static final byte MODE_IDLE = 0;
    public static final byte MODE_TAP = 1;
    /** Hold for {@link #fireAtSeconds}, then let go. */
    public static final byte MODE_TIMED = 2;
    /** Hold until released, or {@link #maxSeconds} caps it. */
    public static final byte MODE_HOLD = 3;

    /**
     * Reserved press slot for an AI cast that names its own ability. Holds are found by slot, so this
     * keeps the lookup single; far above any real bar's capacity.
     */
    public static final int AI_SLOT = 1 << 12;

    // ======================== THE SESSION ========================
    public byte mode = MODE_IDLE;

    /** Empty to let {@link #slot} resolve one off the loadout. */
    public String abilityId = "";

    /**
     * A move to cast by name, bypassing the bind table. A name, not an index, because a reload
     * renumbers moves under a live session.
     */
    public String move = "";

    /**
     * The button this press means, interned through {@link Inputs}. Prefer this over {@link #move}: it
     * walks the same bind table as a player, so state-scoped rows stay reachable.
     */
    public int input = Inputs.NONE;

    /** The loadout slot pressed, or {@link #AI_SLOT}. The handle the hold is refreshed and released through. */
    public int slot = AI_SLOT;

    /** Empty for whichever bar is focused. */
    public String bar = "";

    /**
     * Skip the loadout and the learned gate (also skips a switched-off ability). For kits bound to
     * something the NPC carries rather than knows.
     */
    public boolean forced;

    /** A stance to arm on {@link #abilityId} before the press, or empty. */
    public String state = "";

    public float heldSeconds;

    /** TIMED: let go once {@link #heldSeconds} reaches this. */
    public float fireAtSeconds;

    /** HOLD: greater than 0 lets go at this cap; 0 holds until released. */
    public float maxSeconds;

    /** Whether the press has been dispatched; after that every tick is upkeep on the hold. */
    public boolean pressed;

    /** Set by {@code ReleaseAbility}. */
    public boolean releaseRequested;

    /** Set by {@code StopAbility}: let go as a cancel, so a charge aborts instead of firing. */
    public boolean cancelRequested;

    /** The Ability7 lane an A7 press runs on, or {@link NpcAbility7#NO_LANE} for a gen-4 session. */
    public int a7Lane = NpcAbility7.NO_LANE;

    /** The A7 cast id on {@link #a7Lane} at the press, so a later cast on that lane is not mistaken for ours. */
    public int a7CastId;

    /**
     * An A7 hold the previous session left on its lane when a new one began. An A7 charge with {@code Hang}
     * parks at its top stage until released, so an overwritten session's charge never ends on its own: the
     * lane stayed in Charge, every later press on it was refused, and the NPC stood there until a hit
     * interrupted it. {@link NpcCastIntentSystem} lets go of it before the new press.
     */
    public int abandonedA7Lane = NpcAbility7.NO_LANE;
    public int abandonedA7CastId;

    // ======================== PENDING INTERRUPT ========================
    /**
     * Ends an already running cast (not a press, so outside the session). Posted because the teardown
     * needs the system's command buffer.
     */
    public boolean interruptRequested;
    /** Empty for whatever is running. */
    public String interruptAbility = "";
    public boolean interruptForce;

    // ======================== PENDING STANCE ========================
    /** A stance to arm with no press behind it ({@code SetAbilityState}); {@link #state} is the in-press form. */
    public String armAbility = "";
    public String armState = "";

    /** Combat target to face for the whole session; null keeps the current facing. */
    public transient Ref<EntityStore> targetRef;

    // ======================== THE CAE WATCHDOG ========================
    /** Whether a CAE combat action waits on this session and must be completed when it ends. */
    public boolean fromCae;

    /**
     * Seconds before the waiting {@code Target: Self} combat action is forced through; 0 = none.
     * Not reset by {@link #begin} or {@link #clear}: it belongs to the action, so a replaced session
     * cannot give a stuck action a fresh lease.
     */
    public float caeDeadlineSeconds;

    /** A {@link #fromCae} session ended without completing; the watchdog breaks its action next tick. */
    public boolean caeOrphaned;

    // ======================== PENDING GRANTS ========================
    /** Drained before any press is made; null when none. */
    public List<Grant> grants;

    /** Null when none. */
    public List<Equip> equips;
    /** The bar to focus once the equips land, or empty. */
    public String equipActiveBar = "";

    /** {@code "AbilityId/MoveName"} entries. Drained after grants: the library row must exist first. */
    public List<String> unlockMoves;

    /** {@code "ModId:stacks"} entries; null when none. Drained after grants, with the unlocks. */
    public List<String> grantMods;

    public record Grant(String abilityId, int level) {}

    public record Equip(String bar, int slot, String abilityId, int capacity) {}

    public static ComponentType<EntityStore, NpcCastIntent> getComponentType() {
        return AbilityModule.get().getNpcCastIntentComponentType();
    }

    public boolean isActive() {
        return this.mode != MODE_IDLE;
    }

    public boolean isHolding() {
        return this.pressed && (this.mode == MODE_TIMED || this.mode == MODE_HOLD);
    }

    /** Starts or replaces a session; replacing a CAE session orphans its combat action. */
    public void begin(byte mode, String abilityId, float fireAtSeconds, float maxSeconds,
                      boolean forced, boolean fromCae)
    {
        if (this.fromCae) this.caeOrphaned = true;

        this.mode = mode;
        this.abilityId = abilityId != null ? abilityId : "";
        this.move = "";
        this.state = "";
        this.input = Inputs.NONE;
        this.slot = AI_SLOT;
        this.bar = "";
        this.forced = forced;
        this.heldSeconds = 0.0f;
        this.fireAtSeconds = fireAtSeconds;
        this.maxSeconds = maxSeconds;
        this.pressed = false;
        this.releaseRequested = false;
        this.cancelRequested = false;
        if (this.a7Lane != NpcAbility7.NO_LANE)
        {
            this.abandonedA7Lane = this.a7Lane;
            this.abandonedA7CastId = this.a7CastId;
        }
        this.a7Lane = NpcAbility7.NO_LANE;
        this.a7CastId = 0;
        this.fromCae = fromCae;
        this.targetRef = null;
    }

    /** Ends a session. Same orphan rule as {@link #begin}. */
    public void clear() {
        begin(MODE_IDLE, "", 0.0f, 0.0f, false, false);
    }

    /** Appends (several grant nodes may fire on the same tick before one drain). */
    public void queueGrants(String[] abilityIds, int level)
    {
        if (abilityIds == null) return;

        List<Grant> added = new ArrayList<>();
        for (String abilityId : abilityIds)
        {
            // Roles spell "none" as a blank entry; some builders cannot type an empty array.
            if (abilityId != null && !abilityId.isEmpty()) added.add(new Grant(abilityId, level));
        }
        this.grants = appended(this.grants, added);
    }

    /** Appends, like {@link #queueGrants}. */
    public void queueUnlockMoves(String[] entries) {
        this.unlockMoves = appended(this.unlockMoves, nonEmpty(entries));
    }

    /** Appends, like {@link #queueGrants}. */
    public void queueGrantMods(String[] entries) {
        this.grantMods = appended(this.grantMods, nonEmpty(entries));
    }

    /**
     * Appends one bar's worth of slotting, like {@link #queueGrants}.
     *
     * @param slotBase first slot index; entries land consecutively
     * @param capacity size to create the bar at when the NPC lacks it
     */
    public void queueEquips(String barName, int capacity, int slotBase, String[] abilityIds)
    {
        if (abilityIds == null) return;

        List<Equip> added = new ArrayList<>();
        for (int i = 0; i < abilityIds.length; i++)
        {
            if (abilityIds[i] == null || abilityIds[i].isEmpty()) continue;
            added.add(new Equip(barName != null ? barName : "", slotBase + i, abilityIds[i], capacity));
        }
        this.equips = appended(this.equips, added);
    }

    private static List<String> nonEmpty(String[] entries)
    {
        List<String> kept = new ArrayList<>();
        if (entries == null) return kept;

        for (String entry : entries)
        {
            if (entry != null && !entry.isEmpty()) kept.add(entry);
        }
        return kept;
    }

    /** A new list, never an in-place add, so a drain walking the old one is unaffected. Null stays null when nothing is added. */
    private static <T> List<T> appended(List<T> held, List<T> added)
    {
        if (added.isEmpty()) return held;

        List<T> all = held != null ? new ArrayList<>(held) : new ArrayList<>(added.size());
        all.addAll(added);
        return all;
    }

    @Override
    public Component<EntityStore> clone()
    {
        NpcCastIntent copy = new NpcCastIntent();
        copy.mode = this.mode;
        copy.abilityId = this.abilityId;
        copy.move = this.move;
        copy.input = this.input;
        copy.slot = this.slot;
        copy.bar = this.bar;
        copy.forced = this.forced;
        copy.state = this.state;
        copy.heldSeconds = this.heldSeconds;
        copy.fireAtSeconds = this.fireAtSeconds;
        copy.maxSeconds = this.maxSeconds;
        copy.pressed = this.pressed;
        copy.releaseRequested = this.releaseRequested;
        copy.cancelRequested = this.cancelRequested;
        copy.a7Lane = this.a7Lane;
        copy.a7CastId = this.a7CastId;
        copy.abandonedA7Lane = this.abandonedA7Lane;
        copy.abandonedA7CastId = this.abandonedA7CastId;
        copy.interruptRequested = this.interruptRequested;
        copy.interruptAbility = this.interruptAbility;
        copy.interruptForce = this.interruptForce;
        copy.armAbility = this.armAbility;
        copy.armState = this.armState;
        copy.fromCae = this.fromCae;
        copy.caeDeadlineSeconds = this.caeDeadlineSeconds;
        copy.caeOrphaned = this.caeOrphaned;
        copy.grants = this.grants != null ? new ArrayList<>(this.grants) : null;
        copy.equips = this.equips != null ? new ArrayList<>(this.equips) : null;
        copy.equipActiveBar = this.equipActiveBar;
        copy.unlockMoves = this.unlockMoves != null ? new ArrayList<>(this.unlockMoves) : null;
        copy.grantMods = this.grantMods != null ? new ArrayList<>(this.grantMods) : null;
        return copy;
    }
}
