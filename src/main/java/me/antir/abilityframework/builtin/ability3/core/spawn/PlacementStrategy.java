package me.antir.abilityframework.builtin.ability3.core.spawn;

import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

/**
 * Where a spawn action places what it creates (design doc 4.6). Registered by name in
 * {@link SpawnStrategies#PLACEMENTS} and referenced from JSON as a bare string
 * ({@code "Placement": "LookPoint"}); content plugins add their own without touching core.
 */
public interface PlacementStrategy
{
    /** The base spawn position, or null when this placement cannot produce one (the action decides the fallback). */
    Vector3d position(AbilityContext ctx, SpawnGeometry geometry);
}
