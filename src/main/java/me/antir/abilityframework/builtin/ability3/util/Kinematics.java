package me.antir.abilityframework.builtin.ability3.util;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.entity.knockback.KnockbackComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import me.antir.abilityframework.builtin.ability3.core.dispatch.Variants;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

/**
 * Shared entity-motion writes. The engine knockback recipe (velocity + type + zeroed
 * duration/timer so it applies this tick) was copy-pasted across every action that
 * shoves an entity — this is the one place it lives now.
 */
public final class Kinematics
{
    private Kinematics() {}

    /**
     * The level-plane (horizontal) frame of a look vector — forward along the yaw, right on
     * the flat (up × forward) — the basis every look-relative offset builds on. A degenerate
     * (straight up/down) look falls back to forward +Z.
     */
    public record LevelBasis(double fwdX, double fwdZ, double rightX, double rightZ)
    {
        public static LevelBasis of(Vector3d look)
        {
            double sideLen = Math.sqrt(look.x * look.x + look.z * look.z);
            if (sideLen <= 1.0e-6) return new LevelBasis(0.0, 1.0, 0.0, 0.0);
            return new LevelBasis(look.x / sideLen, look.z / sideLen, look.z / sideLen, -look.x / sideLen);
        }
    }

    /**
     * Scales a launch UNIFORMLY when the receiving entity is airborne, using the same airborne
     * definition as the {@code "Airborne"} variant bit ({@code !onGround && !climbing &&
     * !swimming}) so a gate and a launch can't disagree about being in the air.
     *
     * <p>Uniform is the whole point. Scaling only the horizontal plane changes the launch
     * DIRECTION as well as its strength — a pitched dash (the daggers forward branch launches
     * along a clamped look, so it carries real {@code y}) gets tilted upward as its x/z shrink,
     * which reads in-game as the air dash going somewhere other than where you aimed. Damping
     * all three components preserves the aim and only shortens the throw.
     *
     * <p>Authored per action rather than global: a dodge wants an air nerf, a launcher or a
     * deliberate air-dash ability does not, and one constant can't serve both.
     */
    public static void applyAirScale(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity,
                                     Vector3d velocity, float scale)
    {
        if (scale == 1.0f || accessor == null || entity == null || !entity.isValid()) return;
        if ((Variants.movementBits(accessor, entity) & Variants.AIRBORNE) == 0) return;
        velocity.mul(scale);
    }

    /**
     * One-shot engine knockback write via the tick-scoped {@code ensureComponent}
     * (a plain getComponent+addComponent double-adds and crashes the world thread).
     */
    public static void knockback(AbilityContext ctx, Ref<EntityStore> target, Vector3d velocity, ChangeVelocityType type) {
        knockbackComponent(ctx, target, velocity, type);
    }

    /**
     * The same write, handing back the component so the caller can publish it — a damage-dealing
     * action stamps it on its {@code Damage} as {@code KNOCKBACK_COMPONENT}, which is what lets
     * damage-event systems scale (or cancel, or REVERSE via a negative factor) the shove through
     * {@link KnockbackComponent#addModifier} without knowing who authored it.
     */
    public static KnockbackComponent knockbackComponent(AbilityContext ctx, Ref<EntityStore> target,
                                                        Vector3d velocity, ChangeVelocityType type)
    {
        KnockbackComponent knockback = ctx.ensureComponent(target, KnockbackComponent.getComponentType());
        apply(knockback, velocity, type);
        return knockback;
    }

    /** Same write for callers without an {@link AbilityContext} (damage/tick systems). */
    public static void knockback(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                 Ref<EntityStore> target, Vector3d velocity, ChangeVelocityType type)
    {
        if (target == null || !target.isValid()) return;
        KnockbackComponent knockback = PendingComponents.ensure(store, commandBuffer, target,
            KnockbackComponent.getComponentType());
        apply(knockback, velocity, type);
    }

    private static void apply(KnockbackComponent knockback, Vector3d velocity, ChangeVelocityType type)
    {
        knockback.setVelocity(velocity);
        knockback.setVelocityType(type);
        knockback.setDuration(0.0f);
        knockback.setTimer(0.0f);
    }
}
