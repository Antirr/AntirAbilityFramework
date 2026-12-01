package me.antir.abilityframework.builtin.ability3.core.cast;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.core.charge.ChargeObservers;
import me.antir.abilityframework.builtin.ability3.core.charge.ChargeProgress;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ChargeSpec;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.data.CastResult;

/**
 * The CHARGE segment's body (cast-lifecycle-refactor step 6) — the hold, now part of the cast
 * rather than a per-ordinal scratch beside it.
 *
 * <p>What moved here is the charge MATHS every door already shared: effective held seconds (raw
 * hold + banked {@code BoostVar} + the ability's charge bank), and the resolution of that into a
 * completed-tier count plus progress within the tier. It ran in three places before — the two cast
 * doors and the observer feed — and the whole reason it was factored out was that a readout which
 * recomputed it would drift from what letting go actually does. Now there is one copy AND one
 * owner: the live {@link Cast}, which is also what the payload reads.
 */
public final class ChargeRuntime
{
    private ChargeRuntime() {}

    /** Starts the hold clock. Called when the charge segment is armed. */
    static void begin(Cast cast, long tick)
    {
        cast.chargeStartTick = tick;
        cast.tiersFired = 0;
        cast.chargeLevel = 0;
        cast.chargeFraction = 0.0f;
    }

    /**
     * One held tick: advance the charge, fire any tier newly crossed, feed the readout, and
     * auto-fire when the hold reaches full and the move asked for it.
     *
     * <p>Auto-fire ENDS the segment by deadlining it, so a release landing on the same tick finds
     * the charge already gone and is a no-op. That is the decided resolution of the transition-tick
     * race: the auto-fire wins, and the release then means "end the thing it started".
     */
    public static void pulse(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                             Ref<EntityStore> owner, Cast cast, ChargeSpec spec)
    {
        if (spec == null || cast.program == null) return;
        long tick = store.getExternalData().getWorld().getTick();
        int tps = store.getExternalData().getWorld().getTps();
        AbilityProgram.Move move = cast.move();
        if (move == null) return;

        boolean firstTick = tick <= cast.chargeStartTick;
        float rawHeld = Math.max(0.0f, (tick - cast.chargeStartTick) / (float) tps);


        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = CastOps.beginWakeContext(store, commandBuffer, owner, cast, tick);
        float max;
        float held;
        try
        {
            max = ctx.scaled(spec.maxSeconds);
            held = effectiveHeld(ctx, cast.program, spec, rawHeld, max, tick, tps);
            resolve(spec, held, max, (Cast) cast);
        }
        finally
        {
            pool.release(ctx);
        }

        // The press tick fires no tier — a threshold at 0 would otherwise fire before the hold
        // began — but it DOES feed observers, because that is the moment a readout comes up.
        if (!firstTick) fireTiers(store, commandBuffer, owner, cast, spec, max, held);
        if (!ChargeObservers.isEmpty() && spec.readout.showsAnything())
            feed(store, commandBuffer, cast, move, spec, firstTick, rawHeld, held, max);

        if (spec.castAtFull && max > 0.0f && held >= max) cast.endTick = tick;
    }

    /**
     * Whether a release right now should CAST or abort. Below the authored minimum the hold was
     * never worth anything, so the cast fails rather than firing a stunted version of itself.
     */
    public static boolean meetsMinimum(Store<EntityStore> store, Cast cast, ChargeSpec spec)
    {
        if (spec == null || spec.minSeconds == null) return true;
        float min = spec.minSeconds.get(cast.level);
        if (min <= 0.0f) return true;
        int tps = store.getExternalData().getWorld().getTps();
        long tick = store.getExternalData().getWorld().getTick();
        return (tick - cast.chargeStartTick) / (float) tps >= min;
    }

    /** Walks every threshold this hold has newly crossed, firing OnTier once per crossing. */
    private static void fireTiers(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                  Ref<EntityStore> owner, Cast cast, ChargeSpec spec, float max, float held)
    {
        float[] thresholds = spec.thresholds;
        if (thresholds == null || spec.onTier.isEmpty()) return;
        if (cast.tiersFired >= thresholds.length || held < thresholds[cast.tiersFired]) return;

        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        while (cast.tiersFired < thresholds.length && held >= thresholds[cast.tiersFired])
        {
            float threshold = thresholds[cast.tiersFired];
            int fired = ++cast.tiersFired;
            long tick = store.getExternalData().getWorld().getTick();
            AbilityContext ctx = CastOps.beginWakeContext(store, commandBuffer, owner, cast, tick);
            try
            {
                ctx.chargeFraction = max > 0.0f ? Math.min(1.0f, threshold / max) : 1.0f;
                ctx.chargeLevel = fired;
                spec.onTier.run(ctx);
            }
            finally
            {
                pool.release(ctx);
            }
        }
    }

    /**
     * Builds one tick's {@link ChargeProgress} from the LIVE cast and hands it to the observers.
     * The castable probe runs after the context is released — {@code precheckMove} acquires one of
     * its own, and it is gate-probed at exactly the charge reached rather than optimistically, so
     * what an observer draws is what letting go would do.
     */
    private static void feed(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Cast cast,
                             AbilityProgram.Move move, ChargeSpec spec, boolean firstTick,
                             float rawHeld, float held, float max)
    {
        CastResult verdict = AbilityActivator.precheckMove(store, commandBuffer, cast.caster, cast.program.id,
            move.index, cast.chargeLevel, cast.chargeFraction);
        ChargeObservers.tick(new ChargeProgress(store, commandBuffer, cast.caster, cast.program, move,
            move.index, cast.pressOrdinal, cast.level, firstTick, held, rawHeld, max,
            cast.chargeLevel, spec.tierCount(), cast.chargeFraction,
            max > 0.0f ? Math.min(1.0f, held / max) : 1.0f, spec.stepNames, spec.readout, verdict));
    }

    // ==================== the shared charge maths ====================

    /**
     * The EFFECTIVE held seconds a release resolves against: the raw input hold, plus the move's
     * banked {@code BoostVar} units, plus (for an ability declaring a {@code ChargeBank}) the
     * persisted bank.
     *
     * <p>Pure: the charge bank decays from its stored tick without writing, so this may be called
     * every held tick. The bank is read off the context's own caster — it is entity-level state,
     * not per-ability, so there is nothing to thread in.
     */
    public static float effectiveHeld(AbilityContext ctx, AbilityProgram program,
                                      ChargeSpec spec, float rawSeconds, float maxSeconds, long tick, int tps)
    {
        float held = rawSeconds + boostSeconds(ctx, spec, maxSeconds);
        if (program.hasChargeBank && maxSeconds > 0.0f)
        {
            held += AbilityBooks.chargeBank(ctx.commandBuffer, ctx.caster, tick, tps,
                program.chargeBankDecay, program.chargeBankHold) * maxSeconds;
        }
        return held;
    }

    /** The banked BoostVar expressed as charge SECONDS, so it advances the tier — not just the fraction. */
    private static float boostSeconds(AbilityContext ctx, ChargeSpec spec, float maxSeconds)
    {
        if (spec.boostVarKey < 0 || maxSeconds <= 0.0f) return 0.0f;
        return bankedBoost(ctx, spec.boostVarKey) * ctx.scaled(spec.boostPerUnit) * maxSeconds;
    }

    /** The banked BoostVar units held on the caster's AbilityData (0 when absent). */
    public static float bankedBoost(AbilityContext ctx, int key)
    {
        AbilityData data = ctx.commandBuffer.getComponent(ctx.caster, AbilityData.getComponentType());
        return data != null ? (float) data.getNumber(key, 0.0) : 0.0f;
    }

    /** A hold resolved: completed tiers, and 0..1 progress WITHIN the current tier. */
    public record Resolved(int level, float fraction) {}

    /**
     * Resolves the stepped charge from held seconds. With no thresholds the level stays 0 and the
     * fraction is the whole hold — the plain analog charge, so a non-stepped ability behaves
     * exactly as it always did and {@code ChargeScale} is unaffected.
     */
    public static Resolved resolve(ChargeSpec spec, float heldSeconds, float maxSeconds)
    {
        float[] thresholds = spec != null ? spec.thresholds : null;
        if (thresholds == null || thresholds.length == 0)
            return new Resolved(0, maxSeconds > 0.0f ? Math.min(1.0f, heldSeconds / maxSeconds) : 1.0f);

        int step = 0;
        while (step < thresholds.length && heldSeconds >= thresholds[step]) step++;
        if (step == 0)
            return new Resolved(0, thresholds[0] > 0.0f ? Math.min(1.0f, heldSeconds / thresholds[0]) : 1.0f);
        if (step >= thresholds.length) return new Resolved(step, 1.0f);
        float span = thresholds[step] - thresholds[step - 1];
        return new Resolved(step, span > 0.0f ? Math.min(1.0f, (heldSeconds - thresholds[step - 1]) / span) : 1.0f);
    }

    /** {@link #resolve} written onto a live cast. */
    public static void resolve(ChargeSpec spec, float heldSeconds, float maxSeconds, Cast out)
    {
        Resolved resolved = resolve(spec, heldSeconds, maxSeconds);
        out.chargeLevel = resolved.level();
        out.chargeFraction = resolved.fraction();
    }

    /** {@link #resolve} written onto a context — the doors that still resolve outside a cast. */
    public static void resolve(ChargeSpec spec, float heldSeconds, float maxSeconds, AbilityContext out)
    {
        Resolved resolved = resolve(spec, heldSeconds, maxSeconds);
        out.chargeLevel = resolved.level();
        out.chargeFraction = resolved.fraction();
    }

    /**
     * Banked-charge boost with NO held time at all (forced/slotless casts pass -1): the banked
     * units ARE the charge, since the 1.0 "no charge model" default would otherwise beat any
     * partial bank. The var is not consumed here — the payload clears it on whatever it deems a
     * successful cast.
     */
    public static void applyBoostOnly(AbilityContext ctx, ChargeSpec spec, float chargeSeconds)
    {
        if (spec == null || spec.boostVarKey < 0) return;
        float banked = bankedBoost(ctx, spec.boostVarKey);
        float base = chargeSeconds >= 0.0f ? ctx.chargeFraction : 0.0f;
        ctx.chargeFraction = Math.min(1.0f, base + banked * spec.boostPerUnit.get(ctx.level));
    }
}
