package me.antir.abilityframework.builtin.ability3.core.spawn;

import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

/**
 * How a projectile spawn aims (design doc 4.6). Registered by name in
 * {@link SpawnStrategies#AIMS} and referenced from JSON as a bare string
 * ({@code "Aim": "ToFirstTarget"}).
 */
public interface AimStrategy
{
    /** Normalized launch direction from {@code from}, or null to abort the spawn. */
    Vector3d direction(AbilityContext ctx, Vector3d from);
}
