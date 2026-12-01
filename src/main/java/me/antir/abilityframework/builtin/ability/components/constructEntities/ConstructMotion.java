package me.antir.abilityframework.builtin.ability.components.constructEntities;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;

import javax.annotation.Nullable;

/**
 * How a construct moves: still, following an anchor's look, travelling, or orbiting an anchor.
 *
 * <ul>
 * <li>{@link #ORBIT} rides the anchor's position and spaces members by angle; {@link #FOLLOW} rides
 *     its look.</li>
 * <li>The transform is written directly, not through physics: constructs are usually massless markers.</li>
 * <li>The anchor and tick scratch (look, swing, snapping) are not saved; a restored construct re-finds
 *     its owner through {@code ConstructEntity}.</li>
 * </ul>
 */
public final class ConstructMotion implements Component<EntityStore>
{
    /** Hanging where it was left; also the default. */
    public static final byte STILL = 0;
    /** Riding an anchor's look at a fixed distance (held orb). */
    public static final byte FOLLOW = 1;
    /** Travelling along a fixed heading (thrown orb). */
    public static final byte TRAVEL = 2;
    /** Circling an anchor at a fixed radius (carried bead). */
    public static final byte ORBIT = 3;

    /** A release keeps the exact measured heading. */
    public static final byte SNAP_NONE = 0;
    /** Eight compass points, level. */
    public static final byte SNAP_FLAT = 1;
    /** Eight compass points crossed with {@link #PITCH_LADDER}. */
    public static final byte SNAP_COMPASS = 2;

    /**
     * Pitches a {@link #SNAP_COMPASS} release may leave on: down, level, up-slope, up. No down-slope,
     * so a shallow accidental dive snaps to level.
     */
    private static final double[] PITCH_LADDER = {
        -Math.PI / 2.0, 0.0, Math.PI / 4.0, Math.PI / 2.0
    };

    private static final double YAW_STEP = Math.PI / 4.0;

    /** Per-tick blend of measured sweep into the running swing, so a release on a stalled frame still throws. */
    private static final double SWING_BLEND = 0.4;

    public static final BuilderCodec<ConstructMotion> CODEC;

    public byte mode = STILL;

    /** What a FOLLOW rides. Null falls back to the construct's owner. */
    @Nullable
    public Ref<EntityStore> anchor;

    /** How far in front of the anchor to ride. */
    public float distance;

    /** Fraction (0..1) of the remaining gap a follow closes each tick; tick-rate stable, unlike a speed. */
    public float smoothing = 0.35f;

    /**
     * Ride-point offset across and above the look, in the anchor's frame. {@code right} is levelled
     * like a {@code Placement} offset; {@code up} is from eye level (not the feet, unlike a spawn's
     * {@code Offset}).
     */
    public float followRight;
    public float followUp;

    /**
     * Constant closing speed in blocks per second, or 0 for {@link #smoothing} alone. When both are
     * set the smaller step wins.
     */
    public float rate;

    /** One-shot: the next follow tick jumps to the ride point instead of closing toward it. Not saved. */
    public boolean snapping;

    /** Blocks per second. A TRAVEL's speed; while following, the speed actually observed last tick. */
    public double vx;
    public double vy;
    public double vz;

    /** Downward pull in blocks per second squared. */
    public float gravity;

    /** Height above the anchor's feet (not eye) an ORBIT rides at. */
    public float orbitHeight = 1.2f;

    /** Seconds per ORBIT turn; zero or less parks the ring. */
    public float orbitPeriod = 6.0f;

    /**
     * Position on the ring in turns (0..1), fixed for life. Seeded from the entity index by the golden
     * ratio so members never collide and none needs to know the ring size.
     */
    public float orbitPhase;

    /**
     * A TRAVEL's destination, when aimed at a place; meaningful only while {@link #arriving}. Kept so
     * the tick loop can end the flight on arrival. Cleared by anything that re-aims.
     */
    public double toX;
    public double toY;
    public double toZ;

    public boolean arriving;

    /** Whether meeting a solid block ends the construct. */
    public boolean stopOnBlock = true;

    /** The anchor's look last tick (tick scratch, not saved). */
    public double lookX;
    public double lookY;
    public double lookZ;
    public boolean looked;

    /**
     * The crosshair's sweep in blocks per second at the follow distance, blended over ticks. Unlike
     * {@link #vx} it excludes walking and gap-closing, so only a real swing throws on release.
     */
    public double swingX;
    public double swingY;
    public double swingZ;

    /** Ticks of position history kept for {@link #recent} (tick scratch, not saved). */
    public static final int HISTORY = 32;

    /** Where the construct stood at the start of each recent moving tick; a ring, newest at {@link #historyHead}. */
    private final double[] historyX = new double[HISTORY];
    private final double[] historyY = new double[HISTORY];
    private final double[] historyZ = new double[HISTORY];
    private int historyHead = -1;
    private int historyCount;
    private long historyTick = Long.MIN_VALUE;

    public static ComponentType<EntityStore, ConstructMotion> getComponentType() {
        return AbilityModule.get().getConstructMotionComponentType();
    }

    public boolean isMoving() {
        return this.mode != STILL;
    }

    /**
     * Records where the construct stands before this tick's step. A gap in ticks (it stood still, or
     * was unloaded) starts the history over, so a trail never bridges a jump.
     */
    public void remember(double x, double y, double z, long tick)
    {
        if (tick == this.historyTick) return;
        if (tick != this.historyTick + 1) this.historyCount = 0;
        this.historyTick = tick;

        this.historyHead = (this.historyHead + 1) % HISTORY;
        this.historyX[this.historyHead] = x;
        this.historyY[this.historyHead] = y;
        this.historyZ[this.historyHead] = z;
        if (this.historyCount < HISTORY) this.historyCount++;
    }

    /**
     * Copies up to {@code ticks} recorded positions, newest first, into {@code out} as x, y, z triples,
     * or none when the history is stale at {@code now}.
     *
     * @return positions copied
     */
    public int recent(int ticks, long now, double[] out)
    {
        // Stale: the last record is more than a tick old, so the construct has stopped since.
        if (this.historyCount == 0 || now - this.historyTick > 1) return 0;

        int count = Math.min(Math.min(ticks, this.historyCount), out.length / 3);
        for (int i = 0; i < count; i++)
        {
            int at = Math.floorMod(this.historyHead - i, HISTORY);
            out[i * 3] = this.historyX[at];
            out[i * 3 + 1] = this.historyY[at];
            out[i * 3 + 2] = this.historyZ[at];
        }
        return count;
    }

    /** Stops, keeping the anchor and distance. */
    public void still()
    {
        this.mode = STILL;
        this.vx = 0.0;
        this.vy = 0.0;
        this.vz = 0.0;
        this.arriving = false;
        forgetSwing();
    }

    /**
     * Puts the construct on a ring around its anchor. The phase is dealt only on entry, so re-issuing
     * the orbit does not teleport a bead.
     *
     * @param index the construct's own entity index
     */
    public void orbit(float radius, float height, float period, int index)
    {
        boolean entering = this.mode != ORBIT;
        still();
        this.mode = ORBIT;
        this.distance = radius;
        this.orbitHeight = height;
        this.orbitPeriod = period;

        // Golden ratio: successive multiples never fall near each other.
        if (entering) this.orbitPhase = (float) ((index * 0.6180339887498949) % 1.0);
    }

    /** Records a destination so arrival can be noticed; the caller sets the velocity. */
    public void toward(double x, double y, double z)
    {
        this.toX = x;
        this.toY = y;
        this.toZ = z;
        this.arriving = true;
    }

    /**
     * Reached or passed the destination: the sign of the remaining gap along the velocity flips on
     * the crossing step (a distance test can miss it at speed).
     */
    public boolean arrived(double x, double y, double z)
    {
        if (!this.arriving) return false;
        return (this.toX - x) * this.vx + (this.toY - y) * this.vy + (this.toZ - z) * this.vz <= 0.0;
    }

    /**
     * Must also be called when a follow begins, or the first tick diffs against a stale look and arms
     * a phantom swing.
     */
    public void forgetSwing()
    {
        this.looked = false;
        this.swingX = 0.0;
        this.swingY = 0.0;
        this.swingZ = 0.0;
    }

    /**
     * Records the crosshair's sweep this tick from the look delta alone (anchor position held fixed).
     *
     * @param distance the follow distance the arc is swept at
     */
    public void swept(double lookX, double lookY, double lookZ, float distance, int tps)
    {
        if (this.looked)
        {
            double scale = distance * tps;
            blend((lookX - this.lookX) * scale, (lookY - this.lookY) * scale, (lookZ - this.lookZ) * scale);
        }

        this.lookX = lookX;
        this.lookY = lookY;
        this.lookZ = lookZ;
        this.looked = true;
    }

    private void blend(double x, double y, double z)
    {
        this.swingX += (x - this.swingX) * SWING_BLEND;
        this.swingY += (y - this.swingY) * SWING_BLEND;
        this.swingZ += (z - this.swingZ) * SWING_BLEND;
    }

    /**
     * Lets go, travelling with the crosshair's sweep ({@link #swingX}), never the orb's own velocity,
     * so walking or reeling while holding does not throw.
     *
     * @param scale    how much of the swept speed to keep
     * @param minSpeed blocks per second after scaling below which this is a drop (orb goes still); a
     *                 real threshold, since a crosshair is never perfectly parked
     * @param maxSpeed cap in blocks per second so a release cannot beat a launch; zero or less uncapped
     * @param snap     heading lattice the direction is quantised onto; speed is kept
     * @return whether anything was thrown; false means it came to rest
     */
    public boolean drift(float scale, float gravity, boolean stopOnBlock, float minSpeed, float maxSpeed, byte snap)
    {
        double x = this.swingX * scale;
        double y = this.swingY * scale;
        double z = this.swingZ * scale;

        double speed = Math.sqrt(x * x + y * y + z * z);
        if (speed < minSpeed)
        {
            still();
            return false;
        }

        if (maxSpeed > 0.0f && speed > maxSpeed)
        {
            double trim = maxSpeed / speed;
            x *= trim;
            y *= trim;
            z *= trim;
            speed = maxSpeed;
        }

        if (snap != SNAP_NONE)
        {
            double horizontal = Math.sqrt(x * x + z * z);
            double yaw = Math.round(Math.atan2(z, x) / YAW_STEP) * YAW_STEP;
            double pitch = snap == SNAP_FLAT ? 0.0 : nearestPitch(Math.atan2(y, horizontal));

            // Only the direction snaps; the speed is kept.
            double flat = Math.cos(pitch) * speed;
            x = Math.cos(yaw) * flat;
            z = Math.sin(yaw) * flat;
            y = Math.sin(pitch) * speed;
        }

        this.mode = TRAVEL;
        this.vx = x;
        this.vy = y;
        this.vz = z;
        this.gravity = gravity;
        this.stopOnBlock = stopOnBlock;
        // A release is a heading, never a destination.
        this.arriving = false;
        // Spent, so a mid-flight regrab does not inherit the swing that threw it.
        forgetSwing();
        return true;
    }

    private static double nearestPitch(double pitch)
    {
        double best = PITCH_LADDER[0];
        double gap = Math.abs(pitch - best);
        for (int i = 1; i < PITCH_LADDER.length; i++)
        {
            double to = Math.abs(pitch - PITCH_LADDER[i]);
            if (to < gap)
            {
                gap = to;
                best = PITCH_LADDER[i];
            }
        }
        return best;
    }

    @Nullable
    private static double[] savedDestination(ConstructMotion motion) {
        return motion.arriving ? new double[] { motion.toX, motion.toY, motion.toZ } : null;
    }

    private static void restoreDestination(ConstructMotion motion, @Nullable double[] to)
    {
        if (to == null || to.length < 3)
        {
            motion.arriving = false;
            return;
        }
        motion.toward(to[0], to[1], to[2]);
    }

    /** Records what a follow actually moved, as blocks per second. */
    public void observed(double dx, double dy, double dz, int tps)
    {
        this.vx = dx * tps;
        this.vy = dy * tps;
        this.vz = dz * tps;
    }

    @Override
    public Component<EntityStore> clone()
    {
        ConstructMotion copy = new ConstructMotion();
        copy.mode = this.mode;
        copy.anchor = this.anchor;
        copy.distance = this.distance;
        copy.smoothing = this.smoothing;
        copy.followRight = this.followRight;
        copy.followUp = this.followUp;
        copy.rate = this.rate;
        copy.snapping = this.snapping;
        copy.vx = this.vx;
        copy.vy = this.vy;
        copy.vz = this.vz;
        copy.gravity = this.gravity;
        copy.stopOnBlock = this.stopOnBlock;
        copy.toX = this.toX;
        copy.toY = this.toY;
        copy.toZ = this.toZ;
        copy.arriving = this.arriving;
        copy.lookX = this.lookX;
        copy.lookY = this.lookY;
        copy.lookZ = this.lookZ;
        copy.looked = this.looked;
        copy.swingX = this.swingX;
        copy.swingY = this.swingY;
        copy.swingZ = this.swingZ;
        return copy;
    }

    static
    {
        // No anchor: a Ref means nothing across a restart; the owner is re-found via ConstructEntity.
        CODEC = BuilderCodec.builder(ConstructMotion.class, ConstructMotion::new)
            .<Integer>append(new KeyedCodec<>("Mode", Codec.INTEGER),
                (m, v) -> m.mode = v != null ? v.byteValue() : STILL, m -> m.mode == STILL ? null : (int) m.mode)
            .documentation("0 still, 1 following an anchor, 2 travelling, 3 orbiting an anchor.").add()
            .append(new KeyedCodec<>("Distance", Codec.FLOAT),
                (m, v) -> m.distance = v != null ? v : 0.0f, m -> m.distance == 0.0f ? null : m.distance)
            .documentation("How far in front of the anchor a follow rides.").add()
            .append(new KeyedCodec<>("Smoothing", Codec.FLOAT),
                (m, v) -> m.smoothing = v != null ? v : 0.35f, m -> m.smoothing == 0.35f ? null : m.smoothing)
            .documentation("Fraction of the remaining gap a follow closes each tick.").add()
            .append(new KeyedCodec<>("FollowRight", Codec.FLOAT),
                (m, v) -> m.followRight = v != null ? v : 0.0f, m -> m.followRight == 0.0f ? null : m.followRight)
            .documentation("How far across the anchor's levelled look the ride point sits.").add()
            .append(new KeyedCodec<>("FollowUp", Codec.FLOAT),
                (m, v) -> m.followUp = v != null ? v : 0.0f, m -> m.followUp == 0.0f ? null : m.followUp)
            .documentation("How far above the ride point — eye level — the station sits.").add()
            .append(new KeyedCodec<>("Rate", Codec.FLOAT),
                (m, v) -> m.rate = v != null ? v : 0.0f, m -> m.rate == 0.0f ? null : m.rate)
            .documentation("Blocks per second a follow closes its gap at; 0 for the fraction alone.").add()
            .append(new KeyedCodec<>("Vx", Codec.DOUBLE), (m, v) -> m.vx = v != null ? v : 0.0, m -> m.vx == 0.0 ? null : m.vx).add()
            .append(new KeyedCodec<>("Vy", Codec.DOUBLE), (m, v) -> m.vy = v != null ? v : 0.0, m -> m.vy == 0.0 ? null : m.vy).add()
            .append(new KeyedCodec<>("Vz", Codec.DOUBLE), (m, v) -> m.vz = v != null ? v : 0.0, m -> m.vz == 0.0 ? null : m.vz).add()
            .append(new KeyedCodec<>("Gravity", Codec.FLOAT),
                (m, v) -> m.gravity = v != null ? v : 0.0f, m -> m.gravity == 0.0f ? null : m.gravity).add()
            // The phase must be saved: it is seeded from an entity index, which changes across a restart.
            .append(new KeyedCodec<>("OrbitHeight", Codec.FLOAT),
                (m, v) -> m.orbitHeight = v != null ? v : 1.2f, m -> m.orbitHeight == 1.2f ? null : m.orbitHeight)
            .documentation("How far above the anchor's feet an orbit rides.").add()
            .append(new KeyedCodec<>("OrbitPeriod", Codec.FLOAT),
                (m, v) -> m.orbitPeriod = v != null ? v : 6.0f, m -> m.orbitPeriod == 6.0f ? null : m.orbitPeriod)
            .documentation("Seconds for one full turn; 0 parks the ring.").add()
            .append(new KeyedCodec<>("OrbitPhase", Codec.FLOAT),
                (m, v) -> m.orbitPhase = v != null ? v : 0.0f, m -> m.orbitPhase == 0.0f ? null : m.orbitPhase)
            .documentation("Where on the ring this one sits, in turns.").add()
            .append(new KeyedCodec<>("StopOnBlock", Codec.BOOLEAN),
                (m, v) -> m.stopOnBlock = v == null || v, m -> m.stopOnBlock ? null : Boolean.FALSE).add()
            // One key, so flag and point cannot be half-restored; absent means not arriving.
            .append(new KeyedCodec<>("To", Codec.DOUBLE_ARRAY),
                ConstructMotion::restoreDestination, ConstructMotion::savedDestination)
            .documentation("Where a travel is going, when it was aimed at a place.").add()
            .build();
    }
}
