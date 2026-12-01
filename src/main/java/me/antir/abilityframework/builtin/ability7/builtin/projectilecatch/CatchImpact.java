package me.antir.abilityframework.builtin.ability7.builtin.projectilecatch;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.projectile.config.ImpactConsumer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Sits in front of a standard projectile's own impact handler. The engine calls it the tick the
 * projectile touches an entity's hitbox; when that entity wears a {@link ProjectileCatch}, the
 * projectile is frozen and the engine's handler never runs, so the {@code ProjectileHit} chain (its
 * damage, impact particles and sounds) never starts. Every other impact goes to the handler it
 * replaced, unchanged.
 */
final class CatchImpact implements ImpactConsumer, Claimable
{
    /** The engine's handler; null for a client-predicted projectile, whose hit the client reports. */
    @Nullable
    private final ImpactConsumer inner;
    private boolean caught;

    CatchImpact(@Nullable ImpactConsumer inner)
    {
        this.inner = inner;
    }

    @Override
    public void onImpact(@Nonnull Ref<EntityStore> projectile, @Nonnull Vector3d position, @Nullable Vector3i block,
                         @Nullable Ref<EntityStore> target, @Nullable String detail, @Nonnull CommandBuffer<EntityStore> commands)
    {
        // Already caught (on the shell earlier this tick): it is on its way out, so it hits nothing else.
        if (caught) return;
        ProjectileCatch field = target != null ? Freezer.field(commands, target) : null;
        if (field != null && claim())
        {
            Freezer.freeze(commands, projectile, position, target, field);
            return;
        }
        if (inner != null) inner.onImpact(projectile, position, block, target, detail, commands);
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
