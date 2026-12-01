package me.antir.abilityframework.builtin.ability7.builtin.projectilecatch;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * A projectile at the moment it was caught: where it touched, how it was turned, how fast it was going,
 * what it looked like and how to make it fly again. Everything is a copy, so it outlives the projectile
 * it was taken from.
 *
 * @param position   where it touched the catcher's hitbox
 * @param rotation   its body rotation (what the client draws a projectile with)
 * @param head       its head rotation, kept in step with the body by the engine at spawn
 * @param velocity   blocks per second at the catch; a release flies at this speed
 * @param model      its model, with the hitbox scaling the projectile config applied
 * @param catcher    whoever wore the field; a session ref, never saved
 * @param lifeMillis what was left of its despawn timer, given back on release; -1 when it had none
 * @param relaunch   how to rebuild it as a live projectile; null when it cannot be (it is then just dropped)
 */
public record CaughtProjectile(Vector3d position, Rotation3f rotation, Rotation3f head, Vector3d velocity,
                               Model model, @Nullable Ref<EntityStore> catcher, long lifeMillis, @Nullable Relaunch relaunch)
{
}
