package me.antir.abilityframework.builtin.ability3.combat.clash;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;

/**
 * The content-facing seam for declaring a clashable strike. Numbers in, window out — the
 * framework never learns what the score means or which attributes fed it, so any content stack
 * (combat cards, tool movesets, bespoke strikes) can opt its swings into {@link MeleeClashSystem}
 * by calling {@link #open} at dispatch time.
 *
 * <p>A fresh open OVERWRITES any previous window (a new press supersedes the old swing — its
 * pair record with it), which together with lazy tick-expiry is the whole lifecycle: there is
 * deliberately no close-on-swing-end hook to strand.
 */
public final class StrikeWindowOps
{
    private static final HytaleLogger logger = HytaleLogger.forEnclosingClass();

    private StrikeWindowOps() {}

    /**
     * Opens (or overwrites) {@code subject}'s strike window. Captures the dispatching cast's
     * slot/program/runner from {@code ctx} so a lost clash can stagger the combo and interrupt
     * the swing. {@code windowTicks} is the full clash lifetime from now (windup + sweep +
     * whatever grace content grants).
     */
    public static StrikeWindow open(AbilityContext ctx, Ref<EntityStore> subject, long windowTicks,
                                    double score, int weightTier, int kindTier,
                                    float cancelBand, float sameClassDominateRatio,
                                    float coneHalfAngleDeg, float maxClashRange,
                                    float staggerSeconds, float loserKnockback, float cancelKnockback, float knockUp,
                                    String clashParticle, String clashSound,
                                    String winSignal, String loseSignal, String cancelSignal)
    {
        StrikeWindow window = ctx.ensureComponent(subject, StrikeWindow.getComponentType());
        fill(ctx.commandBuffer, subject, window, ctx.tick(), windowTicks, score, weightTier, kindTier,
            cancelBand, sameClassDominateRatio, coneHalfAngleDeg, maxClashRange,
            staggerSeconds, loserKnockback, cancelKnockback, knockUp,
            clashParticle, clashSound, winSignal, loseSignal, cancelSignal);

        // Only the ability path can name a dispatching cast, and that is the whole difference between
        // the two overloads: a lost clash staggers the combo it came from and interrupts its runner.
        window.abilitySlot = ctx.slot;
        window.moveCount = ctx.program != null && ctx.program.moves != null ? ctx.program.moves.length : 0;
        window.castEntryId = ctx.cast != null ? ctx.cast.id : -1;
        return window;
    }

    /**
     * Opens a window for a strike that has NO ability behind it — an engine-native swing, or anything
     * else a host mod dispatches outside the ability pipeline.
     *
     * <p>Identical to the {@link AbilityContext} overload in every way a clash is resolved by; it
     * simply has no cast to address, so a lost clash cannot stagger a combo or interrupt a runner
     * (there is neither). The loser of a native clash still eats the negation, the shove and the
     * signal — which is the part that matters, and the reason a native swing can meet a combat card
     * on equal terms at all.
     *
     * <p>Component creation goes through {@link PendingComponents}, not
     * {@code CommandBuffer.ensureAndGetComponent}: a native swing and an ability strike can open a
     * window for the same entity on one tick, and the engine's ensure is blind to its own pending
     * queue, so both would queue an add and the second flush would throw.
     */
    public static StrikeWindow open(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                    Ref<EntityStore> subject, long windowTicks,
                                    double score, int weightTier, int kindTier,
                                    float cancelBand, float sameClassDominateRatio,
                                    float coneHalfAngleDeg, float maxClashRange,
                                    float staggerSeconds, float loserKnockback, float cancelKnockback, float knockUp,
                                    String clashParticle, String clashSound,
                                    String winSignal, String loseSignal, String cancelSignal)
    {
        StrikeWindow window = PendingComponents.ensure(store, commandBuffer, subject, StrikeWindow.getComponentType());
        fill(commandBuffer, subject, window, store.getExternalData().getWorld().getTick(), windowTicks,
            score, weightTier, kindTier, cancelBand, sameClassDominateRatio, coneHalfAngleDeg, maxClashRange,
            staggerSeconds, loserKnockback, cancelKnockback, knockUp,
            clashParticle, clashSound, winSignal, loseSignal, cancelSignal);

        window.abilitySlot = -1;
        window.moveCount = 0;
        window.castEntryId = -1;
        return window;
    }

    /** Everything both overloads write — the window proper, with no notion of where the strike came from. */
    private static void fill(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> subject, StrikeWindow window,
                             long tick, long windowTicks,
                             double score, int weightTier, int kindTier,
                             float cancelBand, float sameClassDominateRatio,
                             float coneHalfAngleDeg, float maxClashRange,
                             float staggerSeconds, float loserKnockback, float cancelKnockback, float knockUp,
                             String clashParticle, String clashSound,
                             String winSignal, String loseSignal, String cancelSignal)
    {
        window.openTick = tick;
        window.expireTick = tick + Math.max(1L, windowTicks);
        window.score = score;
        window.weightTier = weightTier;
        window.kindTier = kindTier;
        window.cancelBand = cancelBand;
        window.sameClassDominateRatio = sameClassDominateRatio;
        window.coneHalfAngleDeg = coneHalfAngleDeg;
        window.maxClashRange = maxClashRange;
        window.staggerSeconds = staggerSeconds;
        window.loserKnockback = loserKnockback;
        window.cancelKnockback = cancelKnockback;
        window.knockUp = knockUp;
        window.clashParticle = clashParticle != null ? clashParticle : "";
        window.clashSound = clashSound != null ? clashSound : "";
        window.winSignal = winSignal != null ? winSignal : "";
        window.loseSignal = loseSignal != null ? loseSignal : "";
        window.cancelSignal = cancelSignal != null ? cancelSignal : "";
        // A re-press always starts an unresolved window, even when reusing the component.
        window.resolvedOpponent = null;
        window.verdict = StrikeWindow.VERDICT_NONE;
        window.resolvedTick = 0L;
        window.opponentScore = 0.0;
        window.resolvedRatio = 0.0;

        if (AbilityDebug.enabled())
        {
            String line = "window OPEN " + MeleeClashSystem.name(commandBuffer, subject)
                + String.format(" score %.1f (weight %d, kind %d) for %d ticks, cone %.0f deg, range %.1f",
                    score, weightTier, kindTier, window.expireTick - tick, coneHalfAngleDeg, maxClashRange);
            logger.at(java.util.logging.Level.INFO).log("[clash] " + line);
            // NPC strikes report to whoever can see them (MeleeClashSystem.announce), so an NPC
            // fight is observable in-game and not just in the log.
            MeleeClashSystem.announce(commandBuffer, subject, null, line);
        }
    }

    /** Drops {@code subject}'s window outright (content-side hard cancel of a swing). */
    public static void close(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> subject)
    {
        if (subject == null || !subject.isValid()) return;
        drop(commandBuffer, subject, commandBuffer.getComponent(subject, StrikeWindow.getComponentType()));
    }

    /**
     * Queues removal of an already-fetched window, at most once. The buffer still reports the
     * component present until it consumes, so the window itself carries the "already queued"
     * mark — a second remove would reach an archetype without the type and throw.
     */
    static void drop(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> subject, StrikeWindow window)
    {
        if (window == null || window.removalQueued) return;
        window.removalQueued = true;
        commandBuffer.tryRemoveComponent(subject, StrikeWindow.getComponentType());
    }
}
