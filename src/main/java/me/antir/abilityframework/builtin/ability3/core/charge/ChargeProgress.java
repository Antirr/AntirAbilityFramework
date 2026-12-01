package me.antir.abilityframework.builtin.ability3.core.charge;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.CastResult;

import javax.annotation.Nonnull;

/**
 * One tick's worth of a LIVE hold, handed to every registered {@link ChargeObserver} — the read-only
 * view a host mod needs to draw a charge readout without reimplementing the charge maths.
 *
 * <p><b>Everything here is what a RELEASE ON THIS TICK would resolve to</b>, not the raw input hold:
 * {@link #heldSeconds} already carries the move's banked {@code BoostVar} units and the ability's
 * persisted charge bank, and {@link #castResult} is the move's own gate prefix probed at exactly
 * {@link #chargeLevel} rather than optimistically at the top tier. That is the whole point of the
 * seam — a HUD that computed either itself would drift from what letting go actually does, and the
 * drift would only show up as a bar that promised a cast the gate then refused.
 *
 * <p>Instances live for the duration of the observer call and are not retained; copy anything you
 * need to keep.
 */
public final class ChargeProgress
{
    @Nonnull public final Store<EntityStore> store;
    @Nonnull public final CommandBuffer<EntityStore> commandBuffer;
    @Nonnull public final Ref<EntityStore> caster;

    @Nonnull public final AbilityProgram program;
    @Nonnull public final AbilityProgram.Move move;

    /** Index of {@link #move} within the program, and the input slot ordinal being held. */
    public final int moveIndex;
    public final int ordinal;

    /** Ability level this hold resolves at (already clamped to the program's max). */
    public final int level;

    /** True on the tick the press began — the moment to build/show a readout rather than update one. */
    public final boolean firstTick;

    /** Effective held seconds (raw hold + BoostVar + charge bank) and the move's MaxSeconds at this level. */
    public final float heldSeconds;
    public final float maxSeconds;

    /**
     * Seconds the BUTTON has actually been down, with no banked charge folded in — the honest answer
     * to "is this a tap or a hold?", which {@link #heldSeconds} cannot give: a pre-banked focus makes
     * a press worth three seconds of charge the instant it lands, so a readout gated on the effective
     * time would flash up on every quick tap.
     */
    public final float rawHeldSeconds;

    /** Completed threshold steps, and how many the move declares (0 = an unstepped analog charge). */
    public final int chargeLevel;
    public final int tierCount;

    /** Progress 0..1 WITHIN the current step (1.0 once every step is complete). */
    public final float stepFraction;

    /** Progress 0..1 across the WHOLE window ({@code held / maxSeconds}) — the charge bar's fill. */
    public final float fraction;

    /** The move's authored step names, or an empty array when it names none. Never null. */
    @Nonnull public final String[] stepNames;

    /**
     * What this hold asked a readout to show. Never {@link ChargeReadout#None} here — a hold that
     * wants nothing drawn is dropped before the observers are called, so an implementation never has
     * to check for it.
     */
    @Nonnull public final ChargeReadout readout;

    /**
     * What a release on this tick would return: {@link CastResult#OK} means the gate passes at the
     * charge reached so far, so letting go casts. Anything else is why it would not — most often
     * {@link CastResult#CONDITION_FAILED} from a charge-level guard that is not satisfied yet.
     */
    @Nonnull public final CastResult castResult;

    public ChargeProgress(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                          @Nonnull Ref<EntityStore> caster, @Nonnull AbilityProgram program,
                          @Nonnull AbilityProgram.Move move, int moveIndex, int ordinal, int level, boolean firstTick,
                          float heldSeconds, float rawHeldSeconds, float maxSeconds, int chargeLevel, int tierCount,
                          float stepFraction, float fraction, @Nonnull String[] stepNames,
                          @Nonnull ChargeReadout readout, @Nonnull CastResult castResult)
    {
        this.rawHeldSeconds = rawHeldSeconds;
        this.readout = readout;
        this.store = store;
        this.commandBuffer = commandBuffer;
        this.caster = caster;

        this.program = program;
        this.move = move;
        this.moveIndex = moveIndex;
        this.ordinal = ordinal;
        this.level = level;
        this.firstTick = firstTick;
        this.heldSeconds = heldSeconds;
        this.maxSeconds = maxSeconds;
        this.chargeLevel = chargeLevel;
        this.tierCount = tierCount;
        this.stepFraction = stepFraction;
        this.fraction = fraction;
        this.stepNames = stepNames;
        this.castResult = castResult;
    }

    /** Whether letting go right now would cast. */
    public boolean castable() {
        return castResult == CastResult.OK;
    }

    /** The authored name of step {@code index} (0-based), or an empty string when unnamed. */
    @Nonnull
    public String stepName(int index) {
        return index >= 0 && index < stepNames.length ? stepNames[index] : "";
    }
}
