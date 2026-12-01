package me.antir.abilityframework.builtin.ability3.core.action.motion;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

/**
 * The shared pin-session primitive — the Entity-tool carry model every NPC hold routes through
 * ({@code Pin}, {@code Pull} Hold, {@code HoldInFront}): freeze once, snapshot the session into
 * {@link PullHold}, and let {@code PinFollowSystem} drive the captive with absolute transform
 * writes until the session ends ({@code Unpin} / holder despawn / driver stops stamping).
 */
public final class PinOps
{
    private PinOps() {}

    /** Ticks a session survives without a fresh stamp before {@code PullHoldSystem} releases it. */
    public static final int RELEASE_GRACE_TICKS = 6;

    /**
     * Re-capture immunity after a session SELF-EXPIRES ({@link PullHold#expireTick} — the transient
     * mid-flight grab): long enough that the launched holder has flown past before the entity is
     * grabbable again (~1.5s at 30 TPS).
     */
    public static final int TRANSIENT_IMMUNITY_TICKS = 45;

    /**
     * Starts a session: freeze {@code target}, fill its {@link PullHold} and stamp it live.
     * {@code offset} is the anchor relative to the holder's position; {@code vary} (0..1) randomizes
     * reel and trail per captive from a capture-tick/entity hash ({@code ctx.rng} re-seeds
     * identically every construct pulse, so it can NOT supply personality). {@code keepAnim} false
     * resets the captive's Movement clip to Idle (the tool's freeze etiquette).
     */
    public static PullHold capture(AbilityContext ctx, Ref<EntityStore> target, Ref<EntityStore> holder,
                                   Vector3d offset, double captureDistance,
                                   double reelSpeed, double reelRamp, double holdRadius,
                                   double smoothing, double vary, boolean keepAnim, boolean externalStamp)
    {
        ctx.ensureComponent(target, Frozen.getComponentType());
        PullHold hold = ctx.ensureComponent(target, PullHold.getComponentType());
        hold.pinned = true;
        hold.holder = holder;
        hold.pinX = offset.x;
        hold.pinY = offset.y;
        hold.pinZ = offset.z;
        hold.captureDistance = captureDistance;
        long seed = ctx.tick() * 0x9E3779B97F4A7C15L ^ target.hashCode();
        hold.reelSpeed = reelSpeed * jitter(vary, seed, 1);
        hold.reelRamp = reelRamp * jitter(vary, seed, 2);
        hold.holdRadius = holdRadius;
        hold.smoothing = smoothing <= 0.0 ? 0.0 : smoothing * jitter(vary, seed, 3);
        hold.keepAnim = keepAnim;
        hold.externalStamp = externalStamp;
        hold.releaseTick = ctx.tick() + RELEASE_GRACE_TICKS;

        // Frozen halts the role tick but the last Movement clip keeps looping client-side
        // (walking in place) — reset it to Idle like the Entity tool does.
        if (!keepAnim)
        {
            ModelComponent model = ctx.store.getComponent(target, ModelComponent.getComponentType());
            if (model != null && model.getModel() != null && model.getModel().getAnimationSetMap().containsKey("Idle"))
                AnimationUtils.playAnimation(target, AnimationSlot.Movement, "Idle", false, ctx.commandBuffer);
        }
        return hold;
    }

    /**
     * Ends a session now: unfreeze, restore the animation, and leave the marker un-pinned until the
     * stamp lapses as a re-capture immunity window (a hovering holder would otherwise re-grab the
     * released entity the very next pulse). {@code immunityTicks <= 0} clears the marker outright.
     */
    public static void release(AbilityContext ctx, Ref<EntityStore> captive, PullHold hold, int immunityTicks)
    {
        if (hold.pinned && !hold.keepAnim)
            AnimationUtils.stopAnimation(captive, AnimationSlot.Movement, ctx.commandBuffer);
        ctx.commandBuffer.tryRemoveComponent(captive, Frozen.getComponentType());

        if (immunityTicks <= 0)
        {
            ctx.commandBuffer.tryRemoveComponent(captive, PullHold.getComponentType());
            return;
        }
        hold.pinned = false;
        hold.holder = null;
        hold.releaseTick = ctx.tick() + immunityTicks;
    }

    /** Uniform 1±spread factor from a mixed per-captive hash — stable personality per capture. */
    public static double jitter(double spread, long seed, int salt)
    {
        if (spread <= 0.0) return 1.0;
        long h = seed + salt * 0xBF58476D1CE4E5B9L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        double unit = (h >>> 11) / (double) (1L << 53); // 0..1
        return 1.0 + spread * (unit * 2.0 - 1.0);
    }
}
