package me.antir.abilityframework.builtin.ability7.builtin.projectilecatch;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.entity.entities.ProjectileComponent;
import com.hypixel.hytale.server.core.modules.entity.DespawnComponent;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.Intangible;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.modules.physics.util.PhysicsMath;
import com.hypixel.hytale.server.core.modules.projectile.config.StandardPhysicsProvider;
import com.hypixel.hytale.server.core.modules.time.TimeResource;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.RepelField;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Turns a projectile into a frozen copy of itself and back. Catching snapshots it, removes it (keeping
 * what {@link Relaunch} needs) and spawns the stand-in: a model and nothing else (no physics, no
 * interactions, intangible), moved only by {@link CatchSystems.Hold}. Releasing launches a live
 * projectile from the stand-in's place and facing and removes the stand-in.
 */
public final class Freezer
{
    /** Blocks past its catch distance a projectile caught outside the field radius may drift before it flies. */
    private static final double RELEASE_MARGIN = 0.5;

    private Freezer() {}

    /** The field {@code target} wears right now, or null when it has none or it has lapsed. */
    @Nullable
    public static ProjectileCatch field(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> target)
    {
        if (target == null || !target.isValid() || Ability7ProjectileCatchModule.CATCH == null) return null;
        long now = access.getExternalData().getWorld().getTick();
        return Ability7ProjectileCatchModule.CATCH.get(access, target, now);
    }

    /** The catch hook on {@code projectile}, or null when it has none (not a projectile, or the hook could not install). */
    @Nullable
    static Claimable hook(ComponentAccessor<EntityStore> access, Ref<EntityStore> projectile)
    {
        StandardPhysicsProvider physics = access.getComponent(projectile, StandardPhysicsProvider.getComponentType());
        if (physics != null) return physics.getImpactConsumer() instanceof CatchImpact impact ? impact : null;
        return LegacyCatchImpact.of(access.getComponent(projectile, ProjectileComponent.getComponentType()));
    }

    /** How far {@code wearer}'s Repel field has been widened right now, when {@code field} follows it; else 0. */
    static double widen(ComponentAccessor<EntityStore> access, Ref<EntityStore> wearer, ProjectileCatch field)
    {
        if (!field.widens()) return 0;
        RepelField repel = access.getComponent(wearer, RepelField.getComponentType());
        if (repel == null || repel.expiresTick <= access.getExternalData().getWorld().getTick()) return 0;
        return Math.max(0f, repel.widen);
    }

    // ======================== CATCH ========================
    /**
     * Catches {@code projectile}: snapshots it at {@code at} (its own position when null), removes it, and
     * leaves a frozen copy held by {@code catcher}'s field. Returns false when there was no model to copy;
     * the projectile is removed either way, and the caller still owns cancelling any damage.
     */
    public static boolean freeze(CommandBuffer<EntityStore> commands, Ref<EntityStore> projectile, @Nullable Vector3d at,
                                 Ref<EntityStore> catcher, ProjectileCatch field)
    {
        if (!projectile.isValid()) return false;
        Relaunch relaunch = null;
        if (commands.getComponent(projectile, StandardPhysicsProvider.getComponentType()) != null)
        {
            // Keep the whole entity: it has no config id to rebuild it from. Checked at drain, like tryRemoveEntity.
            Holder<EntityStore> kept = EntityStore.REGISTRY.newHolder();
            relaunch = new Relaunch.Standard(kept);
            commands.run(store ->
            {
                if (projectile.isValid()) store.removeEntity(projectile, kept, RemoveReason.REMOVE);
            });
        }
        else
        {
            ProjectileComponent legacy = commands.getComponent(projectile, ProjectileComponent.getComponentType());
            if (legacy != null && legacy.getProjectileAssetName() != null)
                relaunch = new Relaunch.Legacy(legacy.getProjectileAssetName(), legacy.getCreatorUuid());
            commands.tryRemoveEntity(projectile, RemoveReason.REMOVE);
        }

        CaughtProjectile caught = snapshot(commands, projectile, at, catcher, relaunch);
        if (caught == null) return false;
        spawn(commands, caught, field);
        return true;
    }

    /** What {@code projectile} is at this instant, placed at {@code at}; null when it has no model to copy. */
    @Nullable
    public static CaughtProjectile snapshot(ComponentAccessor<EntityStore> access, Ref<EntityStore> projectile, @Nullable Vector3d at,
                                            @Nullable Ref<EntityStore> catcher, @Nullable Relaunch relaunch)
    {
        if (!projectile.isValid()) return null;
        ModelComponent model = access.getComponent(projectile, ModelComponent.getComponentType());
        TransformComponent transform = access.getComponent(projectile, TransformComponent.getComponentType());
        if (model == null || model.getModel() == null || transform == null) return null;

        Rotation3f rotation = new Rotation3f(transform.getRotation());
        HeadRotation head = access.getComponent(projectile, HeadRotation.getComponentType());
        Velocity velocity = access.getComponent(projectile, Velocity.getComponentType());
        Vector3d position = new Vector3d(at != null ? at : transform.getPosition());

        long life = -1;
        DespawnComponent despawn = access.getComponent(projectile, DespawnComponent.getComponentType());
        Instant end = despawn != null ? despawn.getDespawn() : null;
        if (end != null)
        {
            Instant now = access.getResource(TimeResource.getResourceType()).getNow();
            life = Math.max(0L, Duration.between(now, end).toMillis());
        }
        return new CaughtProjectile(position, rotation, head != null ? new Rotation3f(head.getRotation()) : new Rotation3f(rotation),
            velocity != null ? new Vector3d(velocity.getVelocity()) : new Vector3d(), model.getModel(), catcher, life, relaunch);
    }

    /** Spawns the frozen stand-in for a snapshot, held by {@code field} from now on. */
    public static Ref<EntityStore> spawn(ComponentAccessor<EntityStore> access, CaughtProjectile caught, ProjectileCatch field)
    {
        Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
        holder.addComponent(TransformComponent.getComponentType(),
            new TransformComponent(new Vector3d(caught.position()), new Rotation3f(caught.rotation())));
        holder.addComponent(HeadRotation.getComponentType(), new HeadRotation(caught.head()));
        holder.addComponent(NetworkId.getComponentType(), new NetworkId(access.getExternalData().takeNextNetworkId()));

        Model model = caught.model();
        holder.addComponent(ModelComponent.getComponentType(), new ModelComponent(model));
        Box box = model.getBoundingBox();
        if (box != null) holder.addComponent(BoundingBox.getComponentType(), new BoundingBox(box));
        // Pure visual: kept out of the spatial index, so it never blocks or catches anything itself.
        holder.addComponent(Intangible.getComponentType(), Intangible.INSTANCE);
        holder.addComponent(Ability7ProjectileCatchModule.frozenType(), held(access, caught, field));
        holder.ensureComponent(EntityStore.REGISTRY.getNonSerializedComponentType());
        return access.addEntity(holder, AddReason.SPAWN);
    }

    /** The hold state: release direction and speed, yaw offsets, how far out from the catcher it is kept. */
    private static FrozenProjectile held(ComponentAccessor<EntityStore> access, CaughtProjectile caught, ProjectileCatch field)
    {
        FrozenProjectile f = new FrozenProjectile(caught);
        Vector3d v = caught.velocity();
        f.speed = v.length();
        if (f.speed > 1.0e-6) f.facing.set(v).div(f.speed);
        else PhysicsMath.vectorFromAngles(caught.rotation().yaw(), caught.rotation().pitch(), f.facing);

        float heading = PhysicsMath.headingFromDirection(f.facing.x, f.facing.z);
        f.yawOffset = caught.rotation().yaw() - heading;
        f.headYawOffset = caught.head().yaw() - heading;
        f.side = ThreadLocalRandom.current().nextBoolean() ? 1 : -1;
        if (field.linger() > 0f)
        {
            long now = access.getExternalData().getWorld().getTick();
            f.deadline = now + Math.max(1L, Math.round(field.linger() * access.getExternalData().getWorld().getTps()));
        }

        // Kept out at least as far as it was caught: horizontally (or the half-width, for one caught over the head), and
        // released only past the field radius or, for one caught further out than that, a little past where it was caught.
        Ref<EntityStore> catcher = caught.catcher();
        TransformComponent ct = catcher != null && catcher.isValid() ? access.getComponent(catcher, TransformComponent.getComponentType()) : null;
        BoundingBox cb = ct != null ? access.getComponent(catcher, BoundingBox.getComponentType()) : null;
        if (ct != null && cb != null)
        {
            Box b = cb.getBoundingBox();
            Vector3d cp = ct.getPosition();
            double dx = caught.position().x - (cp.x + (b.getMin().x + b.getMax().x) * 0.5);
            double dy = caught.position().y - (cp.y + (b.getMin().y + b.getMax().y) * 0.5);
            double dz = caught.position().z - (cp.z + (b.getMin().z + b.getMax().z) * 0.5);
            double halfWidth = Math.max(b.width(), b.depth()) * 0.5;
            f.keepOut = Math.max(Math.sqrt(dx * dx + dz * dz), halfWidth);
            f.releaseAt = Math.sqrt(dx * dx + dy * dy + dz * dz) + RELEASE_MARGIN;
            f.lastCatcher.set(cp);
            f.tracked = true;
        }
        return f;
    }

    // ======================== RELEASE ========================
    /**
     * Ends the hold: a live projectile flies from the stand-in's place, along its facing, at the caught
     * speed, and the stand-in goes. One that cannot be rebuilt simply disappears.
     */
    public static void release(CommandBuffer<EntityStore> commands, Ref<EntityStore> standIn, FrozenProjectile frozen)
    {
        if (frozen.released) return;
        frozen.released = true;
        CaughtProjectile caught = frozen.caught;
        TransformComponent t = commands.getComponent(standIn, TransformComponent.getComponentType());
        if (caught != null && caught.relaunch() != null && t != null)
        {
            HeadRotation head = commands.getComponent(standIn, HeadRotation.getComponentType());
            Vector3d velocity = new Vector3d(frozen.facing).mul(frozen.speed);
            caught.relaunch().launch(commands, t.getPosition(), t.getRotation(), head != null ? head.getRotation() : t.getRotation(),
                velocity, caught.lifeMillis());
        }
        commands.tryRemoveEntity(standIn, RemoveReason.REMOVE);
    }
}
