package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.action.motion.CancelThrowAction;
import me.antir.abilityframework.builtin.ability3.systems.ThrownMotionSystem;
import org.joml.Vector3d;

/**
 * PROTOTYPE — transient state for an entity thrown by our OWN controlled throw ({@link ThrowEntityAction}
 * + {@link ThrownMotionSystem}), the alternative to the engine-knockback throw. The entity stays
 * {@code Frozen} through the whole flight so the driver system fully owns its motion: we integrate a
 * trajectory we choose (a small launch arc then near-straight cruise via a low {@link #gravity}), face
 * it along travel, and detect the impact ourselves to apply damage — none of which raw engine knockback
 * can do. Not serialized.
 */
public final class ThrownMotion implements Component<EntityStore>
{
    /** Current velocity, blocks/second. Integrated by {@link ThrownMotionSystem} each tick. */
    public final Vector3d velocity = new Vector3d();
    /** Downward acceleration, blocks/second². Low = mostly-straight cruise; high = steep arc. */
    public float gravity = 10.0f;
    /**
     * true = the victim is a PLAYER, thrown via the engine knockback channel (client-simulated) rather than
     * our server-side setPosition driver — because a player's position is client-authoritative and a raw
     * setPosition never propagates. In this mode {@link ThrownMotionSystem} does NOT integrate/move the
     * entity (the client + engine gravity own the arc, giving fall damage for free); the component is just a
     * "being thrown" marker so a throw-tech ({@link CancelThrowAction})
     * can find it and zero the momentum. NPC victims leave this false and use the full setPosition driver.
     */
    public boolean clientDriven = false;
    /** clientDriven only: the entity's position last tick, so the driver can OBSERVE the client-simulated
     * velocity (delta/dt) and detect a block collision (it doesn't own the motion). null = not yet sampled. */
    public Vector3d lastPos;
    /** clientDriven only: set once the entity has actually been moving, so a stationary start (feet on the
     * ground at launch) doesn't instantly count as a collision. */
    public boolean hasFlown = false;
    /** Who threw it (damage attribution on impact). */
    public Ref<EntityStore> thrower;
    /** Damage dealt to the thrown entity (and anything it lands on) at impact. */
    public float impactDamage = 6.0f;
    /** Face the horizontal travel direction each tick (so it doesn't fly sideways-looking). */
    public boolean faceVelocity = true;
    /**
     * Per-second velocity decay applied by the driver — the "slow" throw-tech: an entity teching out
     * of a throw sets this &gt; 0 (via {@link CancelThrowAction})
     * so it bleeds speed instead of flying on, and the flight ends softly once it drops below
     * {@link #endSpeed}. 0 = no decay (a normal throw cruises).
     */
    public float drag = 0.0f;
    /** With {@link #drag} &gt; 0, horizontal speed (blocks/s) at or below which the flight ends and the entity drops. */
    public float endSpeed = 2.0f;
    /** Degrees/second of extra spin (tumble) added on top of facing; 0 = none. */
    public float spinPerSecond = 0.0f;
    /** Accumulated spin, degrees. */
    public float spin;
    /** Ticks elapsed and hard cap so a throw that never hits anything still ends. */
    public int ticks;
    public int maxTicks = 100;

    public ThrownMotion() {}

    public static ComponentType<EntityStore, ThrownMotion> getComponentType() {
        return AbilitiesModule.thrownMotionType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        ThrownMotion c = new ThrownMotion();
        c.velocity.set(this.velocity);
        c.gravity = this.gravity;
        c.clientDriven = this.clientDriven;
        c.lastPos = this.lastPos != null ? new Vector3d(this.lastPos) : null;
        c.hasFlown = this.hasFlown;
        c.thrower = this.thrower;
        c.impactDamage = this.impactDamage;
        c.drag = this.drag;
        c.endSpeed = this.endSpeed;
        c.faceVelocity = this.faceVelocity;
        c.spinPerSecond = this.spinPerSecond;
        c.spin = this.spin;
        c.ticks = this.ticks;
        c.maxTicks = this.maxTicks;
        return c;
    }
}
