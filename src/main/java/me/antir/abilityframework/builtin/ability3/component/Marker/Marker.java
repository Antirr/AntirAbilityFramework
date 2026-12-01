package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.UUID;

/**
 * The abstract marker base: owns the {@code markerUuid}/{@code expiryTick} fields and answers
 * the {@link IMarker} accessors, so concrete marks never re-declare the bookkeeping. It is
 * NEVER registered itself (the old concrete generic mark this class replaced is
 * {@link BasicMarker}), so extending it cannot collide with a registered component type —
 * every concrete mark registers its OWN column (through {@link MarkerRegistry}) and declares
 * its own {@code getComponentType()} and {@code clone()}.
 *
 * <p>It implements the {@link Component} interface (abstractly) rather than leaving that to
 * each subclass for one reason: javac rejects type-parameter intersections that include an
 * interface declaring {@code clone()} ("clone() in Object cannot implement clone() in
 * Component"), so bounds like {@code M extends Marker & Component<EntityStore>} do not
 * compile — with the interface carried here, the marker machinery types the single bound
 * {@code M extends Marker} instead.
 */
public abstract class Marker implements IMarker, Component<EntityStore>
{
    public UUID markerUuid;
    /** Tick the marker lapses; 0 = no expiry. */
    public long expiryTick;

    protected Marker() {}

    protected Marker(UUID markerUuid, long expiryTick)
    {
        this.markerUuid = markerUuid;
        this.expiryTick = expiryTick;
    }

    @Override
    public UUID markerUuid() {
        return markerUuid;
    }

    @Override
    public long expiryTick() {
        return expiryTick;
    }

    /** Whether this marker was placed by the given owner. */
    @Override
    public boolean isFrom(UUID owner) {
        return markerUuid != null && markerUuid.equals(owner);
    }

    @Override
    public boolean expired(long tick) {
        return expiryTick > 0 && tick >= expiryTick;
    }

    /**
     * Re-abstracted publicly: without this, the inherited protected {@link Object#clone}
     * cannot implement {@link Component#clone} and the class fails to compile.
     */
    @Override
    public abstract Component<EntityStore> clone();
}
