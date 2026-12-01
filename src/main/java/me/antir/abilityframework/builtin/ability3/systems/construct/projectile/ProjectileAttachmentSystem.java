package me.antir.abilityframework.builtin.ability3.systems.construct.projectile;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructActions;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileAttachment;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import org.joml.Vector3d;

import javax.annotation.Nonnull;

/**
 * Drives constructs latched onto an entity ({@link ProjectileAttachment}): trail the host at
 * the captured offset, then despawn (firing OnExpire) at the short post-hit lifetime or when
 * the host is gone. The construct's own flight, collision and lifetime are suspended, so a
 * latched fish costs one transform write here — not a sweep — which is the point.
 */
public class ProjectileAttachmentSystem extends EntityTickingSystem<EntityStore>
{
    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(Construct.getComponentType(), ProjectileAttachment.getComponentType());
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        ProjectileAttachment attachment = archetypeChunk.getComponent(entityIdx, ProjectileAttachment.getComponentType());
        Ref<EntityStore> self = archetypeChunk.getReferenceTo(entityIdx);
        if (attachment == null || !self.isValid()) return;

        long tick = store.getExternalData().getWorld().getTick();
        Ref<EntityStore> target = attachment.target;

        boolean expired = attachment.despawnTick > 0 && tick >= attachment.despawnTick;
        TransformComponent targetTransform = target != null && target.isValid()
            ? commandBuffer.getComponent(target, TransformComponent.getComponentType()) : null;
        TransformComponent selfTransform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
        if (expired || targetTransform == null || selfTransform == null)
        {
            expire(store, commandBuffer, self);
            return;
        }

        Vector3d targetPos = targetTransform.getPosition();
        selfTransform.setPosition(new Vector3d(targetPos.x + attachment.offsetX,
            targetPos.y + attachment.offsetY, targetPos.z + attachment.offsetZ));
    }

    /** Fire the projectile's OnExpire (if any) and remove it. */
    private void expire(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self)
    {
        ProjectileBehavior projectile = commandBuffer.getComponent(self, ProjectileBehavior.componentType());
        if (projectile != null && projectile.program != null)
        {
            ConstructProgram def = projectile.program;
            if (!def.onExpire.isEmpty())
                ConstructActions.run(store, commandBuffer, self, def.program, def.onExpire, null);
        }
        commandBuffer.removeEntity(self, RemoveReason.REMOVE);
    }
}
