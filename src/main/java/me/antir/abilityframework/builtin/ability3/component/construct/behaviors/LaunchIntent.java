package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import org.joml.Vector3d;

/**
 * How a construct is meant to start flying, handed from a spawn site to the construct's own
 * {@link ProjectileBehavior} (design doc 8.10). The spawner knows the aim, roll and stagger; the
 * behavior knows the flight tuning. Neither has to know the other's job, which is what lets
 * SpawnConstruct / Volley / WeightedVolley / the bench all spawn a projectile by dropping this on
 * the holder and letting {@code ConstructSystems.BuilderSystem} run the behavior's attach hook.
 *
 * <p>Consumed and removed the moment the projectile is installed, so it never survives a tick.
 */
public class LaunchIntent implements Component<EntityStore>
{
    /** Unit heading; ignored when {@link #plan} defers the launch. */
    public final Vector3d direction = new Vector3d(0.0, 0.0, 1.0);
    public float speedScale = 1.0f;
    /** Roll around the flight axis (degrees); orients destruction/VFX, never flight. */
    public float rollDegrees;
    /** False when the construct already runs its OnTick construct-side (LaunchConstruct). */
    public boolean runDefTick = true;
    /** Non-null: hover near spawn, gather in front of the owner, then fire (Dagon's swarm). */
    public ProjectileBehavior.LaunchPlan plan;
    /** Overrides the construct's own lifetime for this flight; < 0 = use the construct's. */
    public float lifetimeSecondsOverride = -1.0f;

    public static ComponentType<EntityStore, LaunchIntent> getComponentType() {
        return AbilitiesModule.launchIntentType();
    }

    public static LaunchIntent along(Vector3d direction, float speedScale, float rollDegrees)
    {
        LaunchIntent intent = new LaunchIntent();
        intent.direction.set(direction);
        intent.speedScale = speedScale;
        intent.rollDegrees = rollDegrees;
        return intent;
    }

    @Override
    public Component<EntityStore> clone()
    {
        LaunchIntent copy = new LaunchIntent();
        copy.direction.set(direction);
        copy.speedScale = speedScale;
        copy.rollDegrees = rollDegrees;
        copy.runDefTick = runDefTick;
        copy.plan = plan != null ? plan.copy() : null;
        copy.lifetimeSecondsOverride = lifetimeSecondsOverride;
        return copy;
    }
}
