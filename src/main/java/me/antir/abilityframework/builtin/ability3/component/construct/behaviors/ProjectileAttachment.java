package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

/**
 * Latches a construct onto an entity it hit (design doc 8.10). Added by the
 * {@code AttachToTarget} action (placed in a projectile's OnHitEntity): from then on the
 * construct is no longer flying — its Motion/Actions/Timeline channels are suspended, so
 * {@code AbilityProjectileSystem} does nothing for it (no sweeps) — and
 * {@code ProjectileAttachmentSystem} trails it at the captured offset until {@link #despawnTick}
 * or the host is gone. A blade left stuck in the mob. Session-scoped.
 */
public class ProjectileAttachment implements Component<EntityStore>
{
    /** The struck entity this construct rides. */
    public Ref<EntityStore> target;
    /** World-space offset from the target's transform origin, captured at contact. */
    public double offsetX;
    public double offsetY;
    public double offsetZ;
    /** World tick the attached construct despawns; 0 = ride until its own lifetime ends. */
    public long despawnTick;

    public static ComponentType<EntityStore, ProjectileAttachment> getComponentType() {
        return AbilitiesModule.projectileAttachmentType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        ProjectileAttachment copy = new ProjectileAttachment();
        copy.target = target;
        copy.offsetX = offsetX;
        copy.offsetY = offsetY;
        copy.offsetZ = offsetZ;
        copy.despawnTick = despawnTick;
        return copy;
    }
}
