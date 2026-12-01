package me.antir.abilityframework.builtin.ability3.npc;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

/**
 * The NPC-side ability mailbox (one per casting NPC): pending ability grants plus the
 * current charge session, written by the NPC role actions / CAE combat actions and
 * drained by {@link NpcAbilityIntentSystem} on the deferred (command-buffer) path — role
 * instructions and CAE executes never mutate the store directly.
 *
 * <p>Charge sessions model the three NPC charge shapes:
 * <ul>
 *   <li>{@code INSTANT} — fire on the next system tick with no charge.</li>
 *   <li>{@code TIMED} — accumulate for {@code fireAtSeconds}, then fire with that charge.</li>
 *   <li>{@code HOLD} — accumulate until something requests release ({@code releaseRequested},
 *       via the ReleaseAbility action) or the optional {@code maxSeconds} cap auto-releases.</li>
 * </ul>
 * Transient combat state, deliberately non-persistent (same policy as {@code Runners}).
 */
public class NpcAbilityIntent implements Component<EntityStore>
{
    public static final byte MODE_IDLE = 0;
    public static final byte MODE_INSTANT = 1;
    public static final byte MODE_TIMED = 2;
    public static final byte MODE_HOLD = 3;

    public byte mode = MODE_IDLE;
    public String abilityId = "";
    /** Authored move name to cast instead of the main timeline ("" = timeline). */
    public String moveName = "";
    /**
     * Input slot to PRESS instead of naming a move ("" = use {@link #moveName}/timeline).
     * Set, the cast resolves through the same bind dispatch a player's press walks — slot
     * overrides (SetMoveSlot), variant bits and unlock state all apply — so an NPC pressing
     * Use on a toggled ability opens the domain the first time and collapses it the next,
     * exactly as the player does. Naming the move would pin one half of the toggle forever.
     */
    public String slotName = "";
    /**
     * Variant bits this press asks to be resolved under ({@link NpcIntentVariantProvider}
     * ORs them into the live mask) — the AI's stand-in for the inputs a player holds. 0 = press
     * with whatever the NPC's real state says, which is the honest default for a plain cast.
     */
    public int variantMask;
    /** Seconds accumulated in the current session (becomes the cast's chargeSeconds). */
    public float heldSeconds;
    /** TIMED: auto-fire once {@link #heldSeconds} reaches this. */
    public float fireAtSeconds;
    /** HOLD: {@code > 0} auto-releases at this cap; 0 holds until released/stopped. */
    public float maxSeconds;
    /** Skip the learned/unlock gate on the cast (item-bound semantics). */
    public boolean forced;
    /** A CAE combat action is pending on this session and must be completed when it fires. */
    public boolean fromCae;
    /** Set by ReleaseAbility: fire a HOLD session on the next system tick. */
    public boolean releaseRequested;

    /**
     * Seconds left before {@link NpcAbilityIntentSystem} forces through the Self-target combat
     * action waiting on this session; 0 = no action waiting. AAF's own copy of the failure
     * timeout {@code CastAbility} arms on the evaluator, because the engine never decrements
     * that one (see {@link NpcAbilities#breakStalledSelfAction}). Scaled to the windup it
     * guards rather than a flat cap, so a long charge is simply given a long deadline.
     *
     * <p>Deliberately NOT touched by {@link #begin} or {@link #clear}: it belongs to the
     * combat ACTION, not to the session. A session that gets replaced mid-windup must not be
     * able to hand the stuck action a fresh lease.
     */
    public float caeDeadlineSeconds;

    /**
     * Set when a session carrying {@link #fromCae} is cancelled or replaced without firing —
     * the combat action behind it will never be completed by anyone, so the watchdog breaks it
     * on the next tick instead of waiting the deadline out. This is the interrupt path: any
     * caller that stops or steals a session orphans the action by construction, so no call site
     * has to remember to.
     */
    public boolean caeOrphaned;

    /** Combat target to face when the cast fires (AI aim snap); null = keep current facing. */
    public transient Ref<EntityStore> targetRef;

    /** Pending learns, drained (deferred) before any cast fires; null when none. */
    public String[] grantAbilities;
    /** Book level for each entry of {@link #grantAbilities}, index for index. */
    public int[] grantLevels;

    public static ComponentType<EntityStore, NpcAbilityIntent> getComponentType() {
        return AbilitiesModule.npcAbilityIntentType();
    }

    public boolean isCharging() { return mode == MODE_TIMED || mode == MODE_HOLD; }

    public boolean isActive() { return mode != MODE_IDLE; }

    /**
     * Starts (or REPLACES) a session. Replacing one the evaluator was waiting on orphans that
     * combat action — a role instruction casting over a CAE windup is the live case — so the
     * watchdog is told here rather than at every call site.
     */
    public void begin(byte mode, String abilityId, float fireAtSeconds, float maxSeconds, boolean forced, boolean fromCae)
    {
        if (this.fromCae) this.caeOrphaned = true;
        this.mode = mode;
        this.abilityId = abilityId;
        this.moveName = "";
        this.slotName = "";
        this.variantMask = 0;
        this.heldSeconds = 0.0f;
        this.fireAtSeconds = fireAtSeconds;
        this.maxSeconds = maxSeconds;
        this.forced = forced;
        this.fromCae = fromCae;
        this.releaseRequested = false;
        this.targetRef = null;
    }

    /** Cancels a session WITHOUT firing — same orphan rule as {@link #begin}. */
    public void clear()
    {
        if (fromCae) caeOrphaned = true;
        mode = MODE_IDLE;
        abilityId = "";
        moveName = "";
        slotName = "";
        variantMask = 0;
        heldSeconds = 0.0f;
        fireAtSeconds = 0.0f;
        maxSeconds = 0.0f;
        forced = false;
        fromCae = false;
        releaseRequested = false;
        targetRef = null;
    }

    /**
     * Queues a batch of learns at one level, APPENDING to whatever is already pending. Several
     * {@code GrantAbilities} nodes fire on the same tick (a role's main kit and, say, a support
     * technique it should know at a different rank), and the mailbox is drained once — so
     * overwriting here silently dropped every batch but the last. Levels are per entry, which
     * is the whole reason a role would want a second node.
     */
    public void queueGrants(String[] abilityIds, int level)
    {
        if (abilityIds == null || abilityIds.length == 0) return;
        int existing = grantAbilities != null ? grantAbilities.length : 0;
        String[] ids = new String[existing + abilityIds.length];
        int[] levels = new int[ids.length];
        if (existing > 0)
        {
            System.arraycopy(grantAbilities, 0, ids, 0, existing);
            System.arraycopy(grantLevels, 0, levels, 0, existing);
        }
        int count = existing;
        for (String abilityId : abilityIds)
        {
            // Roles spell "no extra abilities" as a blank entry, the same shape the combat-deck
            // lists use — a bare [] cannot be typed by some builders.
            if (abilityId == null || abilityId.isEmpty()) continue;
            ids[count] = abilityId;
            levels[count] = level;
            count++;
        }
        if (count == 0) return;
        grantAbilities = count == ids.length ? ids : java.util.Arrays.copyOf(ids, count);
        grantLevels = count == levels.length ? levels : java.util.Arrays.copyOf(levels, count);
    }

    @Override
    public Component<EntityStore> clone()
    {
        NpcAbilityIntent copy = new NpcAbilityIntent();
        copy.mode = mode;
        copy.abilityId = abilityId;
        copy.moveName = moveName;
        copy.slotName = slotName;
        copy.variantMask = variantMask;
        copy.heldSeconds = heldSeconds;
        copy.fireAtSeconds = fireAtSeconds;
        copy.maxSeconds = maxSeconds;
        copy.forced = forced;
        copy.fromCae = fromCae;
        copy.releaseRequested = releaseRequested;
        copy.caeDeadlineSeconds = caeDeadlineSeconds;
        copy.caeOrphaned = caeOrphaned;
        copy.grantAbilities = grantAbilities != null ? grantAbilities.clone() : null;
        copy.grantLevels = grantLevels != null ? grantLevels.clone() : null;
        return copy;
    }
}
