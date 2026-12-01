package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

import java.util.UUID;

/**
 * The plain "generic" mark (formerly the concrete {@code Marker}, renamed when {@link Marker}
 * became the abstract state base): {@code MarkTarget} writes a bare {@code BasicMarker}, read
 * back by {@code Marked} queries and homing constructs with {@code RequireMark}. Richer marks
 * do NOT extend this — they extend {@link Marker} and register their own {@link ComponentType},
 * so distinct marks coexist on one entity (one component per type) and each is directly
 * queryable/ticked.
 */
public class BasicMarker extends Marker
{
    public BasicMarker() {}

    public BasicMarker(UUID markerUuid, long expiryTick)
    {
        super(markerUuid, expiryTick);
    }

    /**
     * The plain generic-mark component type ({@code MarkTarget}'s designation). Named
     * {@code genericType} rather than {@code getComponentType} to make it unmistakable that
     * this is the ONE registered column of the generic mark, not an inherited accessor.
     */
    public static ComponentType<EntityStore, BasicMarker> genericType() {
        return AbilitiesModule.markerType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        var copy = new BasicMarker();
        copy.markerUuid = markerUuid;
        copy.expiryTick = expiryTick;
        return copy;
    }
}
