package me.antir.abilityframework.builtin.ability3.core.action.fx;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.protocol.ItemAnimation;
import com.hypixel.hytale.server.core.asset.common.BlockyAnimationCache;
import com.hypixel.hytale.server.core.asset.type.itemanimation.config.ItemPlayerAnimations;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Plays an animation on the {@code Target} anchor (default: the caster).
 *
 * <p><b>First-person prime.</b> A {@code KeepPreviousFirstPersonAnimation} clip blends
 * from whatever clip is already in the same slot; a player's {@code Action} slot is cold
 * on a fresh client session, so the first play would "go nowhere" and never end. The
 * first Action-slot play per (player, session) therefore warms the slot with a neutral
 * {@code Idle} and defers the real clip one tick on the timing wheel; every later play is
 * immediate. {@link #resetFpPrime} clears the mark on join (new session = cold again).
 *
 * <p><b>Auto-clear.</b> A played animation otherwise holds its final pose until something
 * stops the slot. With {@code ClearOnFinish} (default true) and no explicit
 * {@code ClearAfter}, the clip's natural length is computed server-side (its
 * {@code firstPerson} BlockyAnimation duration × the ItemAnimation speed, mirroring the
 * engine's {@code Interaction.getAnimationDuration}) and the clear is scheduled for then.
 * Looping/unresolvable clips are left alone. The clear blends out through
 * {@code ReturnAnimation} when given; otherwise the Action slot blends through
 * {@code Idle} (a hard stop snaps the pose) and other slots are stopped outright. The
 * Action-slot blend-out is followed by a scheduled hard stop: a looping Idle left parked
 * in the slot suppresses the locomotion animations (frozen walk/run until an item swap
 * resets the slot), while a stop fired from the already-neutral Idle pose is invisible.
 *
 * <p><b>Ownership.</b> Every play bumps a per-(entity, slot) sequence; a scheduled
 * clear/stop only fires while its own play still owns the slot, so a swing chained
 * before the previous swing's clear (a combo) is never stomped by the older timer.
 *
 * <p>JSON: {@code {"Type": "PlayAnimation", "Slot": "Action", "Animation": "Cast_Forward",
 * "ItemAnimations": "Staff", "SendToSelf": true, "ClearOnFinish": true}}
 */
public class PlayAnimationAction implements Action
{
    public static final BuilderCodec<PlayAnimationAction> CODEC = BuilderCodec.builder(PlayAnimationAction.class, PlayAnimationAction::new)
        .append(new KeyedCodec<>("Slot", new EnumCodec<>(AnimationSlot.class, EnumCodec.EnumStyle.CAMEL_CASE)), (a, v) -> a.slot = v != null ? v : AnimationSlot.Action, a -> a.slot).add()
        .append(new KeyedCodec<>("ItemAnimations", Codec.STRING), (a, v) -> a.itemAnimations = v != null ? v : "", a -> a.itemAnimations)
        .documentation("ItemPlayerAnimations set the clip lives in; empty = the default set.").add()
        .append(new KeyedCodec<>("Animation", Codec.STRING, true), (a, v) -> a.animation = v != null ? v : "", a -> a.animation).add()
        .append(new KeyedCodec<>("SendToSelf", Codec.BOOLEAN), (a, v) -> a.sendToSelf = v != null && v, a -> a.sendToSelf).add()
        .append(new KeyedCodec<>("ClearAfter", ScaledFloat.CODEC), (a, v) -> a.clearAfter = v, a -> a.clearAfter)
        .documentation("Explicit seconds after which to auto-stop (0 = use ClearOnFinish).").add()
        .append(new KeyedCodec<>("ClearOnFinish", Codec.BOOLEAN), (a, v) -> a.clearOnFinish = v == null || v, a -> a.clearOnFinish)
        .documentation("Auto-stop at the clip's natural end when no ClearAfter is set (default true).").add()
        .append(new KeyedCodec<>("ReturnAnimation", Codec.STRING), (a, v) -> a.returnAnimation = v != null ? v : "", a -> a.returnAnimation)
        .documentation("Blend-out clip re-asserted instead of a hard stop when the clear fires.").add()
        .append(new KeyedCodec<>("ReturnItemAnimations", Codec.STRING), (a, v) -> a.returnItemAnimations = v != null ? v : "", a -> a.returnItemAnimations)
        .documentation("Item-animations set for ReturnAnimation; empty = same as ItemAnimations.").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Caster, a -> a.target).add()
        .build();

    private AnimationSlot slot = AnimationSlot.Action;
    private String itemAnimations = "";
    private String animation = "";
    private boolean sendToSelf;
    private ScaledFloat clearAfter = ScaledFloat.of(0.0f);
    private boolean clearOnFinish = true;
    private String returnAnimation = "";
    private String returnItemAnimations = "";
    private Anchor target = Anchor.Caster;

    public PlayAnimationAction() {}

    /** Code-authoring: {@code new PlayAnimationAction("Interact").sendToSelf(true)}. */
    public PlayAnimationAction(String animation) { this.animation = animation != null ? animation : ""; }

    // ---- code-authoring fluent setters ----------
    public PlayAnimationAction sendToSelf(boolean sendToSelf) { this.sendToSelf = sendToSelf; return this; }
    public PlayAnimationAction slot(AnimationSlot slot) { this.slot = slot != null ? slot : AnimationSlot.Action; return this; }
    public PlayAnimationAction target(Anchor target) { this.target = target != null ? target : Anchor.Caster; return this; }
    public PlayAnimationAction returnAnimation(String returnAnimation) { this.returnAnimation = returnAnimation != null ? returnAnimation : ""; return this; }

    /** clip key ({@code itemAnimations animation}) → natural duration seconds (0 = unknown/looping → skip). */
    private static final Map<String, Float> DURATION_CACHE = new ConcurrentHashMap<>();

    /**
     * Players whose first-person {@code Action} slot has been warmed <em>this session</em>.
     * The slot does not stay warm at idle (so it can't be pre-warmed on join) — the first
     * Action play per player warms it instead. Reset on join via {@link #resetFpPrime}.
     */
    private static final Set<UUID> PRIMED_FP = ConcurrentHashMap.newKeySet();
    /** Neutral clip played once to warm a cold {@code Action} slot before the first real animation. */
    private static final String PRIME_ANIM = "Idle";

    /**
     * Per-(entity, slot) play sequence: bumped on every play, snapshotted by the scheduled
     * clear/stop, which no-ops when a newer play owns the slot. Keyed by entity ref index +
     * slot (session-local timers only — a recycled index just means a harmless stale skip).
     */
    private static final Map<Long, Long> PLAY_SEQUENCE = new ConcurrentHashMap<>();
    /**
     * Last clip played per (entity, {@code Action} slot). A fresh {@code PlayAnimation} packet for the clip
     * ALREADY on the slot does not restart it client-side — so a combo that repeats a swing (a lapsed window
     * re-firing the same stage, or two stages sharing a clip) would keep showing the finished pose. When the
     * incoming clip matches, the slot is stopped first to force a clean re-trigger. Action slot only (the
     * first-person overlay); looping/full-body slots restart fine and a stop would hitch them.
     */
    private static final Map<Long, String> LAST_ACTION_CLIP = new ConcurrentHashMap<>();
    /**
     * Seconds after the Idle blend-out before the Action slot is stopped outright. Kept
     * SHORT: while the release is pending the slot shows the looping Idle clip, which
     * overrides locomotion — a long release reads as "animations stopped" when moving.
     * Just long enough for the blend-out to begin; the engine crossfades the stop.
     */
    private static final float RELEASE_SECONDS = 0.1f;

    private static long sequenceKey(Ref<EntityStore> ref, AnimationSlot slot) {
        return ((long) ref.getIndex() << 8) | (slot.ordinal() & 0xFF);
    }

    private static long bumpSequence(Ref<EntityStore> ref, AnimationSlot slot) {
        return PLAY_SEQUENCE.merge(sequenceKey(ref, slot), 1L, Long::sum);
    }

    private static boolean ownsSlot(Ref<EntityStore> ref, AnimationSlot slot, long sequence) {
        Long current = PLAY_SEQUENCE.get(sequenceKey(ref, slot));
        return current != null && current == sequence;
    }

    /**
     * For the first-person {@code Action} slot: if this play repeats the clip already on the slot, stop the
     * slot FIRST (same tick, before the play) so the client restarts it instead of ignoring the identical
     * packet. Records the clip either way. No-op for other slots.
     */
    private void restartIfRepeat(Ref<EntityStore> ref, ComponentAccessor<EntityStore> accessor)
    {
        if (slot != AnimationSlot.Action) return;
        if (animation.equals(LAST_ACTION_CLIP.put(sequenceKey(ref, slot), animation)))
            AnimationUtils.stopAnimation(ref, slot, sendToSelf, accessor);
    }

    /** Clears a player's "Action slot primed" mark — call on player join (fresh session = cold slot). */
    public static void resetFpPrime(UUID uuid)
    {
        if (uuid != null) PRIMED_FP.remove(uuid);
    }

    /** Drops cached clip durations — call when ItemPlayerAnimations assets hot-reload. */
    public static void clearDurationCache()
    {
        DURATION_CACHE.clear();
    }

    @Override
    public void link(LinkContext ctx)
    {
        // "@Name" pulls the clip id from a string Param (e.g. a per-ability OpenAnim override).
        animation = ctx.resolveString(animation);
        if (animation == null || animation.isEmpty()) ctx.error("PlayAnimation is missing its \"Animation\"");
        clearAfter.resolve(ctx, "ClearAfter");
        clearAfter.validateRange(ctx, "ClearAfter", 0.0f, 3600.0f);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target)
        {
            case Caster -> play(ctx, ctx.caster);
            case Self -> play(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                    play(ctx, ctx.targets[i]);
            }
        }
    }

    private void play(AbilityContext ctx, Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid() || animation.isEmpty()) return;

        AbilityScheduler scheduler = ctx.store.getResource(AbilityScheduler.getResourceType());

        // First Action-slot animation for a player warms a cold first-person slot: play a
        // neutral Idle now and defer THIS clip one tick so it blends from the primed clip.
        // Players only — other slots / NPCs play straight through.
        if (slot == AnimationSlot.Action && claimPrime(ctx, ref))
        {
            String itemSet = !itemAnimations.isEmpty() ? itemAnimations : ItemPlayerAnimations.DEFAULT_ID;
            AnimationUtils.playAnimation(ref, slot, itemSet, PRIME_ANIM, sendToSelf, ctx.commandBuffer);

            float clearSeconds = resolveClearSeconds(ctx); // snapshot now; the wheel task has no level
            scheduler.scheduleIn(ctx.tick(), 1, (store, commandBuffer, tick) ->
            {
                if (!ref.isValid()) return;

                long sequence = bumpSequence(ref, slot);
                restartIfRepeat(ref, commandBuffer);
                AnimationUtils.playAnimation(ref, slot, itemSetOrNull(), animation, sendToSelf, commandBuffer);
                scheduleClear(store, tick, ref, clearSeconds, sequence);
            });
            return;
        }

        long sequence = bumpSequence(ref, slot);
        restartIfRepeat(ref, ctx.commandBuffer);
        AnimationUtils.playAnimation(ref, slot, itemSetOrNull(), animation, sendToSelf, ctx.commandBuffer);
        scheduleClear(ctx.store, ctx.tick(), ref, resolveClearSeconds(ctx), sequence);
    }

    private String itemSetOrNull() {
        return itemAnimations.isEmpty() ? null : itemAnimations;
    }

    /** Explicit ClearAfter wins; otherwise (ClearOnFinish, the default) the clip's natural end; 0 = none. */
    private float resolveClearSeconds(AbilityContext ctx)
    {
        float explicit = ctx.scaled(clearAfter);
        if (explicit > 0.0f) return explicit;
        return clearOnFinish ? naturalDurationSeconds(itemAnimations, animation) : 0.0f;
    }

    /** Players-only "first Action play" claim: true exactly once per (player, session). */
    private static boolean claimPrime(AbilityContext ctx, Ref<EntityStore> ref)
    {
        if (ctx.commandBuffer.getComponent(ref, PlayerRef.getComponentType()) == null) return false;
        UUIDComponent uuid = ctx.commandBuffer.getComponent(ref, UUIDComponent.getComponentType());
        return uuid != null && PRIMED_FP.add(uuid.getUuid());
    }

    /**
     * Schedules the auto-clear: the blend-out clip when {@code ReturnAnimation} is set,
     * else (Action slot) a blend through Idle — either way followed by a guarded hard stop
     * {@value #RELEASE_SECONDS}s later so the slot actually EMPTIES (a looping Idle/return
     * clip parked in the Action slot freezes the locomotion animations; stopping from the
     * already-neutral pose is invisible). Other slots without a return stop outright.
     * Every step is sequence-guarded: a newer play owns the slot and cancels the rest.
     * No-op when seconds is 0.
     */
    private void scheduleClear(Store<EntityStore> store, long currentTick, Ref<EntityStore> ref, float seconds, long sequence)
    {
        if (seconds <= 0.0f) return;
        AbilityScheduler scheduler = store.getResource(AbilityScheduler.getResourceType());

        int tps = store.getExternalData().getWorld().getTps();
        // +2 ticks of grace: tick rounding can land the stop just BEFORE the clip's real
        // end, truncating the final frames (reads as stutter). A marginally late stop on
        // a finished clip is invisible; an early one is not.
        int delay = Math.max(1, Math.round(seconds * tps)) + 2;
        scheduler.scheduleIn(currentTick, delay, (s, commandBuffer, tick) ->
        {
            if (!ref.isValid() || !ownsSlot(ref, slot, sequence)) return;

            if (!returnAnimation.isEmpty())
            {
                // An AUTHORED return clip is an intentional hold (a bash blending back into
                // the guard pose) — play it and leave the slot alone.
                String set = !returnItemAnimations.isEmpty() ? returnItemAnimations : itemSetOrNull();
                AnimationUtils.playAnimation(ref, slot, set, returnAnimation, sendToSelf, commandBuffer);
                return;
            }
            if (slot != AnimationSlot.Action)
            {
                AnimationUtils.stopAnimation(ref, slot, sendToSelf, commandBuffer);
                return;
            }

            // Action slot: a hard stop snaps the pose (reads as a stutter at the end of every
            // swing), so blend out through Idle — then RELEASE the slot shortly after: a
            // looping Idle parked here would suppress the locomotion animations.
            AnimationUtils.playAnimation(ref, slot, itemSetOrNull(), PRIME_ANIM, sendToSelf, commandBuffer);
            int releaseDelay = Math.max(1, Math.round(RELEASE_SECONDS * tps));
            scheduler.scheduleIn(tick, releaseDelay, (s2, commandBuffer2, tick2) ->
            {
                if (!ref.isValid() || !ownsSlot(ref, slot, sequence)) return;
                AnimationUtils.stopAnimation(ref, slot, sendToSelf, commandBuffer2);
            });
        });
    }

    /**
     * The played clip's natural length in seconds — its {@code firstPerson}
     * {@link BlockyAnimationCache} duration × the {@link ItemAnimation} speed, mirroring
     * the engine's {@code Interaction.getAnimationDuration}. Returns 0 (⇒ no auto-clear)
     * for a looping clip or any unresolved/cold asset. Cached so the potentially-blocking
     * {@code getNow} fetch runs at most once per clip.
     */
    private static float naturalDurationSeconds(String itemAnimationsId, String animationId)
    {
        if (animationId == null || animationId.isEmpty()) return 0.0f;

        String id = (itemAnimationsId != null && !itemAnimationsId.isEmpty()) ? itemAnimationsId : ItemPlayerAnimations.DEFAULT_ID;
        String key = id + ' ' + animationId;
        Float cached = DURATION_CACHE.get(key);
        if (cached != null) return cached;

        float seconds = 0.0f;
        try
        {
            ItemPlayerAnimations playerAnimations = ItemPlayerAnimations.getAssetMap().getAsset(id);
            if (playerAnimations != null)
            {
                ItemAnimation anim = playerAnimations.getAnimations().get(animationId);
                if (anim != null && !anim.looping && anim.firstPerson != null)
                {
                    BlockyAnimationCache.BlockyAnimation clip = BlockyAnimationCache.getNow(anim.firstPerson);
                    if (clip != null) seconds = (float) (clip.getDurationSeconds() * anim.speed);
                }
            }
        } catch (RuntimeException ignored) {} // Asset store not ready / lookup failed — treat as unknown (skip auto-clear), cache the 0.
        DURATION_CACHE.put(key, seconds);
        return seconds;
    }
}
