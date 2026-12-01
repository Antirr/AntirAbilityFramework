package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

/**
 * Marks a non-player entity that a {@code Pull} (Hold) gravity well has {@code Frozen} and is driving
 * by direct {@code setPosition} toward the well center. The well re-stamps {@link #releaseTick} every
 * tick the entity is captured; {@code PullHoldSystem} unfreezes and clears the entity once the tick
 * passes {@code releaseTick} without a refresh — i.e. the entity left the well or the orb despawned.
 * This lets the stateless per-tick pull hold living NPCs (whose MotionController otherwise eats/rewrites
 * any velocity) without the orb having to track who it froze.
 */
public final class PullHold implements Component<EntityStore>
{
    /** World tick at/after which the freeze is released, unless the well refreshes it first. */
    public long releaseTick;

    /**
     * Set by the {@code Pin} carry (the Entity-tool-style ABSOLUTE transform channel): while true,
     * the session is STICKY — {@code holder} is the pinning construct, {@code pinX/Y/Z} the offset
     * from its center captured at first touch, and {@code PinFollowSystem} places the entity rigidly
     * at holder+offset every tick until the holder despawns (the Entity tool's select-then-drive
     * model; the capture radius only matters for the initial grab). The plain {@code Pull} (Hold)
     * spring never sets this.
     */
    public boolean pinned;
    public Ref<EntityStore> holder;
    public double pinX;
    public double pinY;
    public double pinZ;

    /** Initial offset length at capture — anchors the reel's speed ramp (full speed at the center). */
    public double captureDistance;
    /** Reel speed (blocks/s) at the capture edge and the extra gained approaching the center; per-entity varied. */
    public double reelSpeed;
    public double reelRamp;
    /** Offset length the reel settles at (0 = dead center). */
    public double holdRadius;
    /** Exponential trailing rate for the captive's own motion; per-entity varied so the flock feels alive. */
    public double smoothing;
    /** True = leave the captive's animation alone (no Idle reset on capture, no stop on release). */
    public boolean keepAnim;
    /**
     * True = the session's liveness stamp is refreshed by an EXTERNAL driver (e.g. the grab's Held
     * channel re-anchoring each pulse), so {@code PinFollowSystem} only drives and never refreshes —
     * the session lapses as soon as the driver stops. False (construct wells) = PinFollowSystem
     * refreshes while the holder lives, so only the holder's despawn (or an Unpin) ends it.
     */
    public boolean externalStamp;
    /**
     * World tick this session self-expires (0 = never): {@code PinFollowSystem} releases the captive
     * (with re-capture immunity) once passed, even though the holder still lives. Set for TRANSIENT
     * grabs — entities a LAUNCHED orb sweeps up mid-flight are only dragged for a moment, while
     * pre-launch captives (expire 0) stay connected the whole way.
     */
    public long expireTick;

    // NOTE on release: after an explicit Unpin the marker lingers with pinned=false until
    // releaseTick as a RE-CAPTURE IMMUNITY window (Pin skips any entity that still carries the
    // marker) — otherwise a hovering holder would re-grab the same tick it released.

    public PullHold() {}

    public static ComponentType<EntityStore, PullHold> getComponentType() {
        return AbilitiesModule.pullHoldType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        PullHold c = new PullHold();
        c.releaseTick = this.releaseTick;
        c.pinned = this.pinned;
        c.holder = this.holder;
        c.pinX = this.pinX;
        c.pinY = this.pinY;
        c.pinZ = this.pinZ;
        c.captureDistance = this.captureDistance;
        c.reelSpeed = this.reelSpeed;
        c.reelRamp = this.reelRamp;
        c.holdRadius = this.holdRadius;
        c.smoothing = this.smoothing;
        c.keepAnim = this.keepAnim;
        c.externalStamp = this.externalStamp;
        c.expireTick = this.expireTick;
        return c;
    }
}
