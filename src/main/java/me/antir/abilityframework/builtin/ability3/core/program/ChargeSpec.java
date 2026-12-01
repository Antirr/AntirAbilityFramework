package me.antir.abilityframework.builtin.ability3.core.program;

import me.antir.abilityframework.builtin.ability3.core.charge.ChargeReadout;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

/**
 * Everything a CHARGE segment needs, lowered off the move's authored root {@code Chargeable}
 * (cast-lifecycle-refactor step 6). The authored keys stay exactly where they were on
 * {@code Move} — this derives from them, so no JSON changed.
 *
 * <p>Charging used to sit BESIDE the lifecycle: a per-ordinal scratch on {@code ResolvedSlots},
 * ticked by the interaction, with the cast only coming into existence at release. That is why the
 * charge HUD needed a feed of its own, and why a hold could be charging one move while the slot
 * quietly re-resolved to another. As a segment it is simply the first stretch of the cast, and
 * {@code ChargeProgress} reads the same object the payload will.
 */
public final class ChargeSpec
{
    /** Held seconds below which a release ABORTS instead of casting; null = no minimum. */
    public final ScaledFloat minSeconds;
    /** Full charge, in held seconds. Never null — a charge segment without one cannot exist. */
    public final ScaledFloat maxSeconds;
    /** Authored tiers in seconds, or null = a single implicit tier at {@link #maxSeconds}. */
    public final float[] thresholds;
    /** Display name per tier; may be shorter than the tier list. Never null. */
    public final String[] stepNames;
    /** What a readout should show for this hold. Never null. */
    public final ChargeReadout readout;
    /** Fired once per threshold CROSSING while the input is held; EMPTY = none. */
    public final ActionList onTier;
    /** The hold fires the move itself on reaching {@link #maxSeconds} instead of waiting for release. */
    public final boolean castAtFull;
    /** Banked-charge boost: var units add to the held seconds. -1 = none. */
    public final int boostVarKey;
    public final ScaledFloat boostPerUnit;

    public ChargeSpec(ScaledFloat minSeconds, ScaledFloat maxSeconds, float[] thresholds, String[] stepNames,
                      ChargeReadout readout, ActionList onTier, boolean castAtFull,
                      int boostVarKey, ScaledFloat boostPerUnit)
    {
        this.minSeconds = minSeconds;
        this.maxSeconds = maxSeconds;
        this.thresholds = thresholds;
        this.stepNames = stepNames;
        this.readout = readout;
        this.onTier = onTier != null ? onTier : ActionList.EMPTY;
        this.castAtFull = castAtFull;
        this.boostVarKey = boostVarKey;
        this.boostPerUnit = boostPerUnit;
    }

    /** Number of authored tiers; 0 = the plain analog charge. */
    public int tierCount() {
        return thresholds != null ? thresholds.length : 0;
    }
}
