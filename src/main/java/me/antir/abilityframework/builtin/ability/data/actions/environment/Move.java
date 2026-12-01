package me.antir.abilityframework.builtin.ability.data.actions.environment;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructMotion;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Sets a construct's {@link ConstructMotion}. Normally written in a construct state's
 * {@code OnEnter}, so it runs with the construct as the caster.
 *
 * <pre>
 * { "Move": { "Follow": { "Distance": "@Reach", "Smoothing": 0.4 } } }
 * { "Move": { "Follow": { "Distance": 1.6, "Right": -1.15, "Up": -0.15, "Snap": true } } }
 * { "Move": { "Follow": { "Distance": "@Merge", "Right": 0, "Rate": 1.6 } } }
 * { "Move": { "Orbit":  { "Radius": 1.1, "Height": 1.2, "Period": 7 } } }
 * { "Move": { "Orbit":  { "Radius": 0.5, "Height": 0.9, "Period": 1.5 }, "Anchor": "Target" } }
 * { "Move": { "Travel": { "Speed": 26, "Gravity": 0 } } }
 * { "Move": { "Drift":  { "Scale": 0.6, "MinSpeed": 9, "MaxSpeed": 18, "Snap": "Compass" } } }
 * { "Move": "Still" }
 *
 * "Travel": { "Speed": 26 }                    // the owner's aim (default)
 * "Travel": { "Speed": 26, "Aim": "Self" }     // the construct's own facing
 * "Travel": { "Speed": 40, "Aim": "Motion" }   // carry straight on, faster
 * "Travel": { "Speed": 18, "Gravity": 10, "At": { "X": "@SpotX", "Y": "@SpotY", "Z": "@SpotZ" } }
 * "Travel": { "Speed": 12, "Arrive": false, "At": { ... } }   // aimed through the point, keeps going
 * </pre>
 *
 * <ul>
 * <li>{@code "Follow"}: hold on the anchor's aim ray at {@code Distance}, offset by {@code Right} /
 *     {@code Up}, closed by {@code Smoothing} or {@code Rate}; {@code Snap} starts at the station.
 *     Every field is rewritten each time (a Follow is the whole station, not a patch).</li>
 * <li>{@code "Orbit"}: circle the anchor at {@code Radius}/{@code Height}; members space themselves
 *     ({@link ConstructMotion#orbit}). {@code Period} 0 parks the ring.</li>
 * <li>{@code "Anchor"}: who Follow/Orbit ride (default: the owner). Resolved per execution, usually
 *     {@code Target} inside a sweep's {@code ForEach}; unresolved falls back to the owner.</li>
 * <li>{@code "Drift"}: release that throws if the hold was swinging (the swing is measured from the
 *     anchor's look, not the orb's velocity) and hangs otherwise. {@code Scale},
 *     {@code MinSpeed} (swing threshold), {@code MaxSpeed} (cap), {@code Snap} heading lattice
 *     ({@code Compass} default, {@code Flat}, {@code None}).</li>
 * <li>{@code "Travel"}: launch at {@code Speed}. {@code Aim}: {@code Owner} (default; the moved
 *     construct's owner, since {@code OnEnter} runs as the construct), {@code Self}, {@code Motion}.</li>
 * <li>{@code "At"}: a destination instead of a heading, so a volley converges. Gravity is solved into
 *     the launch, and arrival ends the construct exactly on the point under {@code Arrived}. All three
 *     exactly zero means unaimed and falls back to {@code Aim}. {@code "Arrive": false} (on the Travel)
 *     aims through the point instead: the heading only, no arrival, gravity not solved in.</li>
 * </ul>
 */
public final class Move implements IAction
{
    /** Not a motion mode: a transition that ends as an ordinary {@code TRAVEL}. */
    private static final byte DRIFT = 100;

    private static final byte AIM_OWNER = 0;
    private static final byte AIM_SELF = 1;
    private static final byte AIM_MOTION = 2;

    private final byte mode;

    /** A {@code TRAVEL} destination; null unless {@code At} was authored. */
    @Nullable
    private final Value atX;
    @Nullable
    private final Value atY;
    @Nullable
    private final Value atZ;

    /** {@code TRAVEL} only. */
    private final byte aim;

    /** {@code TRAVEL} with {@code At}: false makes the point a heading only, so the flight does not end there. */
    private boolean arrive = true;

    @Nullable
    private final Value distance;
    @Nullable
    private final Value smoothing;
    @Nullable
    private final Value speed;
    @Nullable
    private final Value gravity;

    private final boolean stopOnBlock;
    private final Subject subject;

    // DRIFT only: speed threshold (blocks/s after scale), cap, and heading lattice.
    @Nullable
    private final Value minSpeed;
    @Nullable
    private final Value maxSpeed;
    private final byte snap;

    // ORBIT only.
    @Nullable
    private Value orbitHeight;
    @Nullable
    private Value orbitPeriod;

    // FOLLOW only; see the matching fields on ConstructMotion.
    @Nullable
    private Value followRight;
    @Nullable
    private Value followUp;
    @Nullable
    private Value followRate;
    private boolean followSnap;

    /** Null means the owner ({@code ConstructSystems} falls back to {@code construct.owner}). */
    @Nullable
    private Subject anchor;

    private Move(byte mode, @Nullable Value distance, @Nullable Value smoothing, @Nullable Value speed,
                 @Nullable Value gravity, boolean stopOnBlock, Subject subject, byte aim,
                 @Nullable Value minSpeed, @Nullable Value maxSpeed, byte snap,
                 @Nullable Value atX, @Nullable Value atY, @Nullable Value atZ)
    {
        this.aim = aim;
        this.atX = atX;
        this.atY = atY;
        this.atZ = atZ;
        this.mode = mode;
        this.distance = distance;
        this.smoothing = smoothing;
        this.speed = speed;
        this.gravity = gravity;
        this.stopOnBlock = stopOnBlock;
        this.subject = subject;
        this.minSpeed = minSpeed;
        this.maxSpeed = maxSpeed;
        this.snap = snap;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        String named = Bson.asString(body);
        if (named != null)
        {
            if (!"Still".equalsIgnoreCase(named) && !"Stop".equalsIgnoreCase(named))
            {
                out.error("Move", "'" + named + "' is not a motion; write \"Still\", or an object"
                    + " with a Follow, an Orbit or a Travel");
                return;
            }
            out.emit(new Move(ConstructMotion.STILL, null, null, null, null, true, Subject.Caster, AIM_OWNER,
                null, null, ConstructMotion.SNAP_NONE, null, null, null));
            return;
        }

        BsonDocument config = Bson.asDoc(body);
        BsonDocument follow = Bson.doc(config, "Follow");
        BsonDocument travel = Bson.doc(config, "Travel");
        BsonDocument drift = Bson.doc(config, "Drift");
        BsonDocument orbit = Bson.doc(config, "Orbit");
        Subject subject = Subject.of(config, "Target", out, Subject.Caster);

        if (orbit != null)
        {
            Move move = new Move(ConstructMotion.ORBIT,
                Bson.has(orbit, "Radius") ? out.value(Bson.get(orbit, "Radius"), "Orbit.Radius", 1.1f) : null,
                null, null, null, false, subject, AIM_OWNER, null, null, ConstructMotion.SNAP_NONE, null, null, null);
            move.orbitHeight = Bson.has(orbit, "Height")
                ? out.value(Bson.get(orbit, "Height"), "Orbit.Height", 1.2f) : null;
            move.orbitPeriod = Bson.has(orbit, "Period")
                ? out.value(Bson.get(orbit, "Period"), "Orbit.Period", 6.0f) : null;
            move.anchor = anchor(config, out);
            out.emit(move);
            return;
        }

        if (drift != null)
        {
            out.emit(new Move(DRIFT, null, null,
                Bson.has(drift, "Scale") ? out.value(Bson.get(drift, "Scale"), "Drift.Scale", 0.6f) : null,
                Bson.has(drift, "Gravity") ? out.value(Bson.get(drift, "Gravity"), "Drift.Gravity", 0.0f) : null,
                Bson.bool(drift, "StopOnBlock", true), subject, AIM_OWNER,
                Bson.has(drift, "MinSpeed") ? out.value(Bson.get(drift, "MinSpeed"), "Drift.MinSpeed", 6.0f) : null,
                Bson.has(drift, "MaxSpeed") ? out.value(Bson.get(drift, "MaxSpeed"), "Drift.MaxSpeed", 0.0f) : null,
                snap(drift, out), null, null, null));
            return;
        }

        if (follow != null)
        {
            Move move = new Move(ConstructMotion.FOLLOW,
                out.value(Bson.get(follow, "Distance"), "Follow.Distance", 3.0f),
                Bson.has(follow, "Smoothing") ? out.value(Bson.get(follow, "Smoothing"), "Follow.Smoothing", 0.35f) : null,
                null, null, true, subject, AIM_OWNER, null, null, ConstructMotion.SNAP_NONE, null, null, null);
            move.anchor = anchor(config, out);
            move.followRight = Bson.has(follow, "Right")
                ? out.value(Bson.get(follow, "Right"), "Follow.Right", 0.0f) : null;
            move.followUp = Bson.has(follow, "Up")
                ? out.value(Bson.get(follow, "Up"), "Follow.Up", 0.0f) : null;
            move.followRate = Bson.has(follow, "Rate")
                ? out.value(Bson.get(follow, "Rate"), "Follow.Rate", 0.0f) : null;
            move.followSnap = Bson.bool(follow, "Snap", false);
            out.emit(move);
            return;
        }
        if (travel != null)
        {
            BsonDocument at = Bson.doc(travel, "At");
            Move move = new Move(ConstructMotion.TRAVEL, null, null,
                out.value(Bson.get(travel, "Speed"), "Travel.Speed", 20.0f),
                Bson.has(travel, "Gravity") ? out.value(Bson.get(travel, "Gravity"), "Travel.Gravity", 0.0f) : null,
                Bson.bool(travel, "StopOnBlock", true), subject, aim(travel, out), null, null,
                ConstructMotion.SNAP_NONE,
                at != null ? out.value(Bson.get(at, "X"), "Travel.At.X", 0.0f) : null,
                at != null ? out.value(Bson.get(at, "Y"), "Travel.At.Y", 0.0f) : null,
                at != null ? out.value(Bson.get(at, "Z"), "Travel.At.Z", 0.0f) : null);
            move.arrive = Bson.bool(travel, "Arrive", true);
            if (!move.arrive && at == null)
                out.error("Travel.Arrive", "only means something beside \"At\" — without a point there is"
                    + " nothing to arrive at");
            out.emit(move);
            return;
        }
        out.error("Move", "names none of Follow, Orbit, Travel or Drift");
    }

    /** Read from the outer body, beside {@code Target}. */
    @Nullable
    private static Subject anchor(BsonDocument config, AbilityCompile out)
    {
        return Bson.has(config, "Anchor") ? Subject.of(config, "Anchor", out, Subject.Caster) : null;
    }

    /** {@code Compass} by default: the raw last-tick heading is rarely an intended direction. */
    private static byte snap(BsonDocument drift, AbilityCompile out)
    {
        String named = Bson.str(drift, "Snap", "Compass");
        return switch (named)
        {
            case "None", "Raw" -> ConstructMotion.SNAP_NONE;
            case "Flat" -> ConstructMotion.SNAP_FLAT;
            case "Compass" -> ConstructMotion.SNAP_COMPASS;
            default ->
            {
                out.error("Drift.Snap", "'" + named + "' is not a heading lattice — write Compass (the"
                    + " default: eight points crossed with level, up-slope and the two verticals), Flat"
                    + " to keep every release along the ground, or None for the raw measured heading");
                yield ConstructMotion.SNAP_COMPASS;
            }
        };
    }

    private static byte aim(BsonDocument travel, AbilityCompile out)
    {
        String named = Bson.str(travel, "Aim", "Owner");
        return switch (named)
        {
            case "Owner" -> AIM_OWNER;
            case "Self" -> AIM_SELF;
            case "Motion" -> AIM_MOTION;
            default ->
            {
                out.error("Travel.Aim", "'" + named + "' is not a heading — write Owner (the default,"
                    + " and what a launch means), Self for the construct's own facing, or Motion to"
                    + " carry straight on");
                yield AIM_OWNER;
            }
        };
    }

    /** Null (the owner) when unauthored or unresolved. */
    @Nullable
    private Ref<EntityStore> ride(AbilityContext ctx) {
        return this.anchor != null ? this.anchor.resolve(ctx) : null;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        ConstructMotion motion = PendingAttach.attach(ctx.getStore(), target,
            ConstructMotion.getComponentType(), ConstructMotion::new, ctx.tick());

        if (this.mode == ConstructMotion.STILL)
        {
            motion.still();
            ctx.worked = true;
            return;
        }

        if (this.mode == DRIFT)
        {
            // Below MinSpeed this is a drop: the orb just hangs.
            motion.drift(this.speed != null ? this.speed.get(ctx) : 0.6f,
                this.gravity != null ? this.gravity.get(ctx) : 0.0f, this.stopOnBlock,
                this.minSpeed != null ? this.minSpeed.get(ctx) : 6.0f,
                this.maxSpeed != null ? this.maxSpeed.get(ctx) : 0.0f, this.snap);
            ctx.worked = true;
            return;
        }

        if (this.mode == ConstructMotion.ORBIT)
        {
            // The construct's index seeds the phase so the ring spaces itself; re-entry keeps the spot.
            motion.anchor = ride(ctx);
            motion.orbit(this.distance != null ? this.distance.get(ctx) : 1.1f,
                this.orbitHeight != null ? this.orbitHeight.get(ctx) : 1.2f,
                this.orbitPeriod != null ? this.orbitPeriod.get(ctx) : 6.0f,
                target.getIndex());
            ctx.worked = true;
            return;
        }

        if (this.mode == ConstructMotion.FOLLOW)
        {
            motion.mode = ConstructMotion.FOLLOW;
            motion.anchor = ride(ctx);
            // A new hold (or reach change) measures its swing from now, so the angle between two
            // holds cannot arm a release.
            motion.forgetSwing();
            motion.distance = this.distance != null ? this.distance.get(ctx) : 3.0f;
            if (this.smoothing != null) motion.smoothing = clamp(this.smoothing.get(ctx));
            // Always written, so a previous Follow's rate or offset does not stick.
            motion.followRight = this.followRight != null ? this.followRight.get(ctx) : 0.0f;
            motion.followUp = this.followUp != null ? this.followUp.get(ctx) : 0.0f;
            motion.rate = this.followRate != null ? Math.max(0.0f, this.followRate.get(ctx)) : 0.0f;
            if (this.followSnap) motion.snapping = true;
            ctx.worked = true;
            return;
        }

        if (launchAt(ctx, target, motion))
        {
            ctx.worked = true;
            return;
        }

        Vector3d heading = heading(ctx, target, motion);
        if (heading == null) return;

        double speed = this.speed != null ? this.speed.get(ctx) : 20.0;
        motion.mode = ConstructMotion.TRAVEL;
        motion.vx = heading.x * speed;
        motion.vy = heading.y * speed;
        motion.vz = heading.z * speed;
        motion.gravity = this.gravity != null ? this.gravity.get(ctx) : 0.0f;
        motion.stopOnBlock = this.stopOnBlock;
        // Clear any earlier At destination.
        motion.arriving = false;
        ctx.worked = true;
    }

    /**
     * The launch that arrives at the {@code At} point. Flight time is straight-line distance over
     * {@code Speed}; the vertical velocity carries the whole drop. The {@code + step} compensates for
     * {@link me.antir.abilityframework.builtin.ability.systems.ConstructSystems} applying gravity
     * before moving.
     *
     * @return false when there is nothing to aim at, leaving the heading launch to run
     */
    private boolean launchAt(AbilityContext ctx, Ref<EntityStore> target, ConstructMotion motion)
    {
        if (this.atX == null || this.atY == null || this.atZ == null) return false;

        double x = this.atX.get(ctx);
        double y = this.atY.get(ctx);
        double z = this.atZ.get(ctx);
        // The origin is the "unaimed" sentinel.
        if (x == 0.0 && y == 0.0 && z == 0.0) return false;

        TransformComponent transform = ctx.getComponent(target, TransformComponent.getComponentType());
        if (transform == null) return false;

        Vector3d delta = new Vector3d(x, y, z).sub(transform.getPosition());
        double distance = delta.length();
        double speed = this.speed != null ? this.speed.get(ctx) : 20.0;
        // Already there, or no speed: fall back to the heading launch.
        if (distance < 1.0e-3 || speed <= 0.0) return false;

        if (!this.arrive)
        {
            // Heading only: aimed THROUGH the point, so a construct that is not standing on its owner's
            // look ray still converges on what the owner is looking at.
            delta.div(distance);
            Vector3d look = heading(ctx, target, motion);
            // A point behind the construct along the look (a wall nearer than the orb) would throw it
            // back at its owner; launch down the look instead.
            if (look != null && delta.dot(look) <= 0.0) return false;

            motion.mode = ConstructMotion.TRAVEL;
            motion.vx = delta.x * speed;
            motion.vy = delta.y * speed;
            motion.vz = delta.z * speed;
            motion.gravity = this.gravity != null ? this.gravity.get(ctx) : 0.0f;
            motion.stopOnBlock = this.stopOnBlock;
            motion.arriving = false;
            return true;
        }

        double gravity = this.gravity != null ? this.gravity.get(ctx) : 0.0;
        double flight = distance / speed;
        double step = 1.0 / Math.max(1, ctx.tps());

        motion.mode = ConstructMotion.TRAVEL;
        motion.vx = delta.x / flight;
        motion.vy = delta.y / flight + gravity * (flight + step) * 0.5;
        motion.vz = delta.z / flight;
        motion.gravity = (float) gravity;
        motion.stopOnBlock = this.stopOnBlock;
        motion.toward(x, y, z);
        return true;
    }

    /**
     * Falls back to the moved entity's own facing, which tracks its holder while held and its
     * velocity while flying.
     */
    @Nullable
    private Vector3d heading(AbilityContext ctx, Ref<EntityStore> target, ConstructMotion motion)
    {
        if (this.aim == AIM_MOTION)
        {
            Vector3d moving = new Vector3d(motion.vx, motion.vy, motion.vz);
            if (moving.lengthSquared() > 1.0e-9) return moving.normalize();
        }

        if (this.aim == AIM_OWNER)
        {
            // The moved construct's owner, which differs when one construct throws another.
            ConstructEntity construct = ctx.getStore().getComponent(target, ConstructEntity.getComponentType());
            if (construct != null && construct.isOwnerLive())
            {
                Vector3d owner = Aim.direction(ctx.getStore(), construct.owner);
                if (owner != null) return owner;
            }
        }

        return Aim.direction(ctx.getStore(), target);
    }

    private static float clamp(float value) {
        return value < 0.01f ? 0.01f : Math.min(value, 1.0f);
    }
}
