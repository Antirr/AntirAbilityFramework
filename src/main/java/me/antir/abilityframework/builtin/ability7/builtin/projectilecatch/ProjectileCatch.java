package me.antir.abilityframework.builtin.ability7.builtin.projectilecatch;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.core.status.Held;

/**
 * A field that catches projectiles before they land. One flying in stops on a shell {@link #reach}
 * blocks out from the wearer's hitbox (closer the faster it flies, {@link #stopDistance}), is taken out
 * of the world there, its damage and hit effects never happen, and a frozen copy hangs in its place
 * ({@link Freezer}). Copies near a wearer walking at them are pushed and turned out of the way, the
 * nearer the more ({@link #sway}), and become live projectiles again ({@link Relaunch}) when they fall
 * outside {@link #radius}, when {@link #linger} runs out, or when the field drops.
 *
 * <pre>
 * { "CatchProjectiles": 15 }
 * { "CatchProjectiles": { "Seconds": 15, "Hold": false, "Radius": 4, "Reach": 2, "HalfSpeed": 40, "Sway": 0.75, "Widen": false, "Turn": 1, "Linger": 0 } }
 * </pre>
 *
 * Raised inside a held move it lasts while that move runs ({@code Hold}, default true), like a guard;
 * {@code { "ClearStatus": "ProjectileCatch" }} drops it early.
 */
public final class ProjectileCatch extends Held
{
    /** Seconds a caught projectile may hang before it is released anyway; 0 = as long as the field holds it. */
    float linger;
    /** Blocks from the wearer's centre past which a frozen projectile falls out of the field and flies again. */
    float radius = 4f;
    /** How much a projectile pushed around the wearer turns with the push: 1 keeps its angle to the body, 0 keeps its heading. */
    float turn = 1f;
    /** Blocks out from the hitbox a projectile with no speed stops at. */
    float reach = 2f;
    /** Speed (blocks per second) at which the stop distance is halved; 0 = speed does not matter. */
    float halfSpeed = 40f;
    /** Blocks past a frozen projectile's own spot within which a wearer walking at it starts pushing it. */
    float sway = 0.75f;
    /** Whether {@code reach} and {@code radius} grow with the wearer's {@code WidenRepel} (Infinity's Widen). */
    boolean widens;

    public static ProjectileCatch raised(float linger, float radius, float turn, float reach, float halfSpeed, float sway, boolean widens)
    {
        ProjectileCatch c = new ProjectileCatch();
        c.linger = Math.max(0f, linger);
        c.radius = Math.max(0.5f, radius);
        c.turn = turn;
        c.reach = Math.max(0f, reach);
        c.halfSpeed = Math.max(0f, halfSpeed);
        c.sway = Math.max(0f, sway);
        c.widens = widens;
        return c;
    }

    /**
     * Blocks out from the hitbox a projectile flying at {@code speed} stops: {@code (Reach + widen) / (1 + speed / HalfSpeed)},
     * {@code widen} being what the wearer's field has been widened by ({@link #widens}), else 0.
     */
    public double stopDistance(double speed, double widen)
    {
        double r = reach + widen;
        return halfSpeed > 0f ? r / (1.0 + speed / halfSpeed) : r;
    }

    public float linger() {
        return linger;
    }

    public float radius() {
        return radius;
    }

    public float turn() {
        return turn;
    }

    public float reach() {
        return reach;
    }

    public float halfSpeed() {
        return halfSpeed;
    }

    public float sway() {
        return sway;
    }

    public boolean widens() {
        return widens;
    }

    @Override
    public Component<EntityStore> clone()
    {
        ProjectileCatch c = raised(linger, radius, turn, reach, halfSpeed, sway, widens);
        return copyHeld(c);
    }

    @Override
    public String toString() {
        return "ProjectileCatch{radius " + radius + ", reach " + reach + " (half at " + halfSpeed + " b/s), sway " + sway
            + (widens ? ", widens" : "") + ", turn " + turn + ", linger " + linger + "s}";
    }
}
