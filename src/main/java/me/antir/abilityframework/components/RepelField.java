package me.antir.abilityframework.components;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import me.antir.abilityframework.AbilityFrameworkPlugin;

/**
 * A keep-out field carried by an entity: {@code Pull} in reverse. Nothing is launched. A body is
 * slowed as it closes on the carrier and cannot get closer than {@link #wall}.
 *
 * <h2>Two bands</h2>
 * <ul>
 *   <li><b>The slow band</b>, from {@link #outer} in to the wall. The most a body may close per
 *       second falls from {@link #approach} at the rim to zero at the wall, so walking in feels
 *       like wading into something that thickens. Only the INWARD part of its motion is touched:
 *       backing off and circling stay free.</li>
 *   <li><b>The wall</b>, inside {@link #wall}. Anything in here goes back out, solved like a pull
 *       ({@code depth / time}, floored and capped). The anchor is re-read every tick, so a carrier
 *       that walks into somebody shoves them ahead of it at its own pace.</li>
 * </ul>
 *
 * <h2>Measured motion, not reported motion</h2>
 * The field has to know how fast a body is closing, and {@code VelocityUtil.current} cannot say: for
 * an NPC it reads only the external velocity, and the AI's own walking is not in it. So the field
 * remembers where each body (and the carrier) was last tick ({@link #tracks}, {@link #selfX}). What
 * it then DOES differs by who owns the body's position; {@code RepelSystems} says why.
 *
 * <p>Re-armed by its verb on a pulse and lapses on {@link #expiresTick}, so a pulse that stops
 * (a stance torn down, a caster gone) cannot leave a field standing. Session-only for the same
 * reason as {@link PulledBy}.
 */
public final class RepelField implements Component<EntityStore>
{
    // ======================== SHAPE ========================
    /** Radius nothing may cross, to the body's edge, in blocks. */
    public float wall = 2.0f;

    /** Where the slow band starts, in blocks. At or inside {@link #wall} means no slow band. */
    public float outer;

    /** Extra radius added on top of both bands, eased toward {@link #widenTarget}. Survives a rearm. */
    public float widen;

    /**
     * What {@code WidenRepel} asked for. The live {@link #widen} walks toward it at {@link #grow}
     * blocks a second: a wall that jumps a block in one tick puts every body inside it at once and
     * throws them all out together.
     */
    public float widenTarget;

    /** Blocks per second the field grows or shrinks toward {@link #widenTarget}. */
    public float grow = 3.0f;

    /** How far above the carrier's feet the field is centred. */
    public double up;

    // ======================== STRENGTH ========================
    /** Most a body may close per second at the rim of the slow band, in blocks/s. */
    public float approach = 6.0f;

    /** Shape of the slow band: 1 is linear, higher holds the slowdown back until close to the wall. */
    public float curve = 1.0f;

    /** Seconds the wall takes to push a body back out from where it is. The strength dial. */
    public float time = 0.15f;

    /** Floor and ceiling on the wall's outward speed, in blocks/s. 0 for none. */
    public float minSpeed;
    public float maxSpeed;

    /** Fraction of an error corrected per tick. Below 1 so client lag does not ring. */
    public float gain = 0.6f;

    /**
     * Speed multiplier a PLAYER is left with at the wall while closing (1 at the slow band's rim).
     * Above zero on purpose: the slow lifts once they are measured moving away, and a player held at
     * zero could never be measured doing that.
     */
    public float slowFloor = 0.15f;

    /** Horizontal correction for role-driven NPCs, or 0 for the default. See {@code VelocityUtil}. */
    public double npcScale;

    // ======================== POLICY ========================
    public int limit = 16;
    public boolean constructs;

    /** World tick the field lapses on unless re-armed. */
    public long expiresTick;

    // ======================== MEMORY ========================
    /**
     * The carrier's own horizontal motion, measured the same way as the bodies'. Both bands work on
     * the CLOSING speed, so a carrier walking at somebody pushes them ahead at its own pace instead
     * of waiting for them to be inside the wall.
     */
    public double selfX;
    public double selfZ;
    public double selfVX;
    public double selfVZ;
    public long selfSeen;

    /** Last seen position and smoothed radial speed per body, by store index. Pruned every tick. */
    public final Int2ObjectOpenHashMap<Track> tracks = new Int2ObjectOpenHashMap<>();

    public static final class Track
    {
        public double x;
        public double z;
        /** Outward positive, blocks per second, smoothed. */
        public double radial;
        public long seen;

        /** Edge distance after last tick's correction, for an NPC's positional hold. NaN when unknown. */
        public double edge = Double.NaN;

        /** Outward speed an NPC is being carried at, blocks per second, smoothed. */
        public double carry;

        /** Outward velocity the field has added to a player and not yet taken back. */
        public double injected;

        /** The speed multiplier last published for a player, or 1 when none stands. */
        public float slow = 1.0f;
    }

    public static ComponentType<EntityStore, RepelField> getComponentType() {
        return AbilityFrameworkPlugin.repelFieldType();
    }

    public float wallRadius() {
        return this.wall + this.widen;
    }

    public float outerRadius() {
        return Math.max(this.outer, this.wall) + this.widen;
    }

    @Override
    public Component<EntityStore> clone()
    {
        RepelField copy = new RepelField();
        copy.wall = this.wall;
        copy.outer = this.outer;
        copy.widen = this.widen;
        copy.widenTarget = this.widenTarget;
        copy.grow = this.grow;
        copy.slowFloor = this.slowFloor;
        copy.up = this.up;
        copy.approach = this.approach;
        copy.curve = this.curve;
        copy.time = this.time;
        copy.minSpeed = this.minSpeed;
        copy.maxSpeed = this.maxSpeed;
        copy.gain = this.gain;
        copy.npcScale = this.npcScale;
        copy.limit = this.limit;
        copy.constructs = this.constructs;
        copy.expiresTick = this.expiresTick;
        return copy;
    }
}
