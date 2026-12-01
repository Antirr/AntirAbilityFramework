package me.antir.abilityframework.builtin.ability7.builtin.projectilecatch;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.function.consumer.QuadConsumer;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.entity.entities.ProjectileComponent;
import com.hypixel.hytale.server.core.modules.physics.SimplePhysicsProvider;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.lang.reflect.Field;

/**
 * {@link CatchImpact} for legacy projectiles ({@code LaunchProjectile}: skeleton archers and most NPC
 * shots). Their hit plays its particles and sound and then deals damage, all inside one handler, so the
 * damage filter alone would be too late for the effects. The handler is a protected field with no
 * setter on {@link SimplePhysicsProvider}, so it is swapped by reflection; if that ever fails, the
 * damage filter still stops the damage and only the effects get through.
 */
final class LegacyCatchImpact implements QuadConsumer<Ref<EntityStore>, Vector3d, Ref<EntityStore>, ComponentAccessor<EntityStore>>, Claimable
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    @Nullable
    private static final Field IMPACT = find();

    @Nullable
    private final QuadConsumer<Ref<EntityStore>, Vector3d, Ref<EntityStore>, ComponentAccessor<EntityStore>> inner;
    private boolean caught;

    private LegacyCatchImpact(@Nullable QuadConsumer<Ref<EntityStore>, Vector3d, Ref<EntityStore>, ComponentAccessor<EntityStore>> inner)
    {
        this.inner = inner;
    }

    @Nullable
    private static Field find()
    {
        try
        {
            Field f = SimplePhysicsProvider.class.getDeclaredField("impactConsumer");
            f.setAccessible(true);
            return f;
        }
        catch (ReflectiveOperationException | RuntimeException e)
        {
            LOGGER.atWarning().log("[ability7] legacy projectiles cannot be caught at impact (%s); the damage filter still cancels their damage", e);
            return null;
        }
    }

    /** Puts a catch hook in front of the projectile's impact handler, once. */
    @SuppressWarnings("unchecked")
    static void wrap(@Nullable ProjectileComponent projectile)
    {
        if (IMPACT == null || projectile == null) return;
        SimplePhysicsProvider physics = projectile.getSimplePhysicsProvider();
        try
        {
            Object current = IMPACT.get(physics);
            if (current instanceof LegacyCatchImpact) return;
            IMPACT.set(physics, new LegacyCatchImpact((QuadConsumer<Ref<EntityStore>, Vector3d, Ref<EntityStore>, ComponentAccessor<EntityStore>>) current));
        }
        catch (IllegalAccessException e)
        {
            LOGGER.atWarning().log("[ability7] could not hook a legacy projectile: %s", e);
        }
    }

    /** The hook on {@code projectile}, or null when it has none. */
    @Nullable
    static LegacyCatchImpact of(@Nullable ProjectileComponent projectile)
    {
        if (IMPACT == null || projectile == null) return null;
        try
        {
            return IMPACT.get(projectile.getSimplePhysicsProvider()) instanceof LegacyCatchImpact hook ? hook : null;
        }
        catch (IllegalAccessException e)
        {
            return null;
        }
    }

    @Override
    public void accept(Ref<EntityStore> projectile, Vector3d position, @Nullable Ref<EntityStore> target, ComponentAccessor<EntityStore> access)
    {
        // Already caught (on the shell earlier this tick): it is on its way out, so it hits nothing else.
        if (caught) return;
        if (target != null && access instanceof CommandBuffer<EntityStore> commands)
        {
            ProjectileCatch field = Freezer.field(commands, target);
            if (field != null && claim())
            {
                Freezer.freeze(commands, projectile, position, target, field);
                return;
            }
        }
        if (inner != null) inner.accept(projectile, position, target, access);
    }

    @Override
    public boolean claimed() {
        return caught;
    }

    @Override
    public boolean claim()
    {
        if (caught) return false;
        caught = true;
        return true;
    }
}
