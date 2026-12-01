package me.antir.abilityframework.builtin.ability.data.fx;

import com.hypixel.hytale.protocol.ItemAnimation;
import com.hypixel.hytale.server.core.asset.common.BlockyAnimationCache;
import com.hypixel.hytale.server.core.asset.type.itemanimation.config.ItemPlayerAnimations;

import javax.annotation.Nullable;
import java.util.concurrent.CompletableFuture;

/**
 * A clip's length and whether it blends from the previous clip, read off its {@code ItemAnimation}.
 *
 * <ul>
 * <li>Never blocks the world thread. {@code BlockyAnimationCache.getNow} joins a disk read on a cold
 *     cache, so the cache is only probed via {@code get()}; an unresolved clip answers "ask again" and
 *     {@link #prefetch} starts loads at compile time.</li>
 * <li>Callers treat unresolved as conservative: unknown length holds the pose, unknown blending warms
 *     the first-person overlay.</li>
 * </ul>
 */
public final class Clips
{
    public static final Clips UNKNOWN = new Clips(0.0f, true);

    /** Natural length in seconds, or 0 for a looping or unmeasurable clip. */
    private final float seconds;
    /** {@code keepPreviousFirstPersonAnimation}: set on base swings, not on {@code Interact}. */
    private final boolean blendsFromPrevious;

    private Clips(float seconds, boolean blendsFromPrevious)
    {
        this.seconds = seconds;
        this.blendsFromPrevious = blendsFromPrevious;
    }

    public float seconds() {
        return this.seconds;
    }

    public boolean blendsFromPrevious() {
        return this.blendsFromPrevious;
    }

    /** Called at compile time to start the async load, so the first play already knows its length. */
    public static void prefetch(@Nullable String set, @Nullable String animation) {
        resolve(set, animation);
    }

    /**
     * The clip's facts, or null when not loaded yet (ask again). Callers cache non-null answers and
     * keep retrying null ones. Looping clips report 0 length.
     *
     * @param set the {@code ItemPlayerAnimations} id, or null for {@code Default} (a guess: the real
     *            set depends on the entity's model)
     */
    @Nullable
    public static Clips resolve(@Nullable String set, @Nullable String animation)
    {
        if (animation == null || animation.isEmpty()) return UNKNOWN;

        try
        {
            ItemPlayerAnimations animations = ItemPlayerAnimations.getAssetMap()
                .getAsset(set != null && !set.isEmpty() ? set : ItemPlayerAnimations.DEFAULT_ID);
            if (animations == null) return null;

            ItemAnimation clip = animations.getAnimations().get(animation);
            if (clip == null) return null;

            if (clip.looping) return new Clips(0.0f, clip.keepPreviousFirstPersonAnimation);

            // Third person is the fallback for NPC-only clips.
            String source = clip.firstPerson != null ? clip.firstPerson : clip.thirdPerson;
            if (source == null) return new Clips(0.0f, clip.keepPreviousFirstPersonAnimation);

            // get(), never getNow(): getNow joins a cold load on this (world) thread.
            CompletableFuture<BlockyAnimationCache.BlockyAnimation> pending = BlockyAnimationCache.get(source);
            if (pending == null || !pending.isDone()) return null;

            BlockyAnimationCache.BlockyAnimation blocky =
                pending.isCompletedExceptionally() ? null : pending.getNow(null);
            return new Clips(playbackSeconds(blocky, clip.speed), clip.keepPreviousFirstPersonAnimation);
        }
        catch (RuntimeException ignored)
        {
            // Asset store not up yet: retryable.
            return null;
        }
    }

    /**
     * Authored duration divided by speed. Speed is a rate; the engine's
     * {@code Interaction.getAnimationDuration} multiplies instead, which does not match what is on screen.
     *
     * @return 0 for a missing clip
     */
    private static float playbackSeconds(@Nullable BlockyAnimationCache.BlockyAnimation blocky, float speed)
    {
        if (blocky == null) return 0.0f;
        if (speed <= 0.0f) return (float) blocky.getDurationSeconds();
        return (float) (blocky.getDurationSeconds() / speed);
    }
}
