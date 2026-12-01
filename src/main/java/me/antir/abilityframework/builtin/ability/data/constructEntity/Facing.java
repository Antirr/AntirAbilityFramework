package me.antir.abilityframework.builtin.ability.data.constructEntity;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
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
 * Which way a spawn POINTS, as {@link Placement} is where it lands.
 *
 * <pre>
 * "Facing": "Aim"                                    // the caster's look (default)
 * "Facing": "Flat"                                   // the caster's look, levelled
 * "Facing": { "Yaw": 30 }                            // thirty degrees to the caster's right
 * "Facing": { "Pitch": -15, "Roll": 90, "Tilt": true }
 * "Facing": { "From": "Target" }                     // point at whatever the sweep found
 * "Facing": { "From": "World", "Yaw": 90 }           // the same compass heading, whoever cast it
 * "Facing": { "RandomRoll": 180 }                    // a slash at a fresh angle every cast
 * "Facing": { "Jitter": 4, "Fixed": true }           // a heading wobble, pinned for the cast
 * </pre>
 *
 * <p>The heading is what every directional behaviour of the construct (Line queries, Travel with
 * {@code Aim: "Self"}, structure octants) is measured from.
 *
 * <ul>
 * <li>Angles in degrees, offsets from the base. {@code Yaw} positive to the caster's right (same right
 *     as {@link Placement}'s {@code Offset.Right}); {@code Pitch} positive up. Conversion to engine yaw
 *     goes through {@link Aim#rotationOf} only.</li>
 * <li>Pitch goes on the head; the body gets yaw only unless {@code Tilt}, so summons don't lie on their
 *     side. {@code Tilt} persists so travel keeps nosing along its flight.</li>
 * <li>{@code Roll} is body-only and never re-pointed by travel; a {@code Blade} volume's cut plane uses
 *     the rolled frame.</li>
 * <li>{@code Jitter} (yaw/pitch wobble) and {@code RandomRoll} are hashed from the cast, not drawn from an
 *     RNG: compiled actions are shared and parked instructions re-enter, so a re-entered volley must
 *     reproduce its angles. {@code Fixed} leaves the tick out of the hash (same angles every beat).</li>
 * </ul>
 */
public final class Facing
{
    private static final int FROM_AIM = 0;
    /** The caster's look with the pitch dropped. */
    private static final int FROM_FLAT = 1;
    /** From the spawn point towards the subject; the caster's look when there is no subject. */
    private static final int FROM_TARGET = 2;
    /** World absolute, zero yaw down {@code -Z}. */
    private static final int FROM_WORLD = 3;

    /** Clamp short of the poles, where yaw stops meaning anything. */
    private static final double PITCH_LIMIT = Math.toRadians(89.0);

    /**
     * First hash index for facing draws; shot {@code n} uses {@code SALT + 3n .. +2}. Kept clear of a
     * volley's own per-shot draws on the same seed ({@code 2n}, {@code 2n+1}, {@code n + 0x5F5E}),
     * which would otherwise correlate.
     */
    private static final int SALT = 0x20000;

    /** Yaw wobble, pitch wobble, roll. */
    private static final int DRAWS = 3;

    /** What a spawn with no {@code Facing} gets. */
    public static final Facing AIM = new Facing(FROM_AIM, null, null, null, false, null, null, false);

    private final int from;

    @Nullable
    private final Value yaw;
    @Nullable
    private final Value pitch;
    @Nullable
    private final Value roll;

    private final boolean tilt;

    /** Symmetric yaw/pitch wobble, degrees. */
    @Nullable
    private final Value jitter;

    /** Roll drawn in {@code [0, this)} degrees. */
    @Nullable
    private final Value randomRoll;

    private final boolean fixed;

    private Facing(int from, @Nullable Value yaw, @Nullable Value pitch, @Nullable Value roll,
                   boolean tilt, @Nullable Value jitter, @Nullable Value randomRoll, boolean fixed)
    {
        this.from = from;
        this.yaw = yaw;
        this.pitch = pitch;
        this.roll = roll;
        this.tilt = tilt;
        this.jitter = jitter;
        this.randomRoll = randomRoll;
        this.fixed = fixed;
    }

    // ======================== AUTHORING ========================
    public static Facing compile(@Nullable BsonValue authored, AbilityCompile out)
    {
        if (authored == null || authored.isNull()) return AIM;

        String named = Bson.asString(authored);
        if (named != null)
        {
            int from = baseOf(named);
            if (from < 0)
            {
                out.error("Facing", "'" + named + "' is not a base; write \"Aim\", \"Flat\","
                    + " \"Target\", \"World\", or an object with Yaw / Pitch / Roll");
                return AIM;
            }
            return from == FROM_AIM ? AIM : new Facing(from, null, null, null, false, null, null, false);
        }

        BsonDocument config = Bson.asDoc(authored);
        String base = Bson.str(config, "From", "Aim");
        int from = baseOf(base);
        if (from < 0)
        {
            out.error("Facing.From", "'" + base + "' is not a base; write \"Aim\" (the default),"
                + " \"Flat\", \"Target\" or \"World\"");
            from = FROM_AIM;
        }

        return new Facing(from,
            Bson.has(config, "Yaw") ? out.value(Bson.get(config, "Yaw"), "Facing.Yaw", 0.0f) : null,
            Bson.has(config, "Pitch") ? out.value(Bson.get(config, "Pitch"), "Facing.Pitch", 0.0f) : null,
            Bson.has(config, "Roll") ? out.value(Bson.get(config, "Roll"), "Facing.Roll", 0.0f) : null,
            Bson.bool(config, "Tilt", false),
            Bson.has(config, "Jitter") ? out.value(Bson.get(config, "Jitter"), "Facing.Jitter", 0.0f) : null,
            Bson.has(config, "RandomRoll")
                ? out.value(Bson.get(config, "RandomRoll"), "Facing.RandomRoll", 0.0f) : null,
            Bson.bool(config, "Fixed", false));
    }

    private static int baseOf(String named)
    {
        if ("Aim".equalsIgnoreCase(named) || "Caster".equalsIgnoreCase(named)) return FROM_AIM;
        if ("Flat".equalsIgnoreCase(named) || "Level".equalsIgnoreCase(named)) return FROM_FLAT;
        if ("Target".equalsIgnoreCase(named)) return FROM_TARGET;
        if ("World".equalsIgnoreCase(named) || "Fixed".equalsIgnoreCase(named)) return FROM_WORLD;
        return -1;
    }

    // ======================== RESOLUTION ========================
    /**
     * @param heading unit direction the construct is born looking along, or null to leave the caller's
     * @param roll    degrees about that heading
     * @param tilt    whether the body takes the pitch as well as the yaw
     */
    public record Pose(@Nullable Vector3d heading, float roll, boolean tilt)
    {
        public static final Pose NONE = new Pose(null, 0.0f, false);
    }

    public Pose pose(AbilityContext ctx, @Nullable Vector3d at) {
        return pose(ctx, at, 0.0f, 0.0f, 0.0f, 0);
    }

    /**
     * With a volley's per-shot angles added on top of the authored ones.
     *
     * @param shot volley shot index, so each shot draws its own angles; 0 for a single spawn
     */
    public Pose pose(AbilityContext ctx, @Nullable Vector3d at, float extraYaw, float extraPitch,
                     float extraRoll, int shot)
    {
        Vector3d base = base(ctx, at);

        double yawDegrees = (this.yaw != null ? this.yaw.get(ctx) : 0.0f) + extraYaw;
        double pitchDegrees = (this.pitch != null ? this.pitch.get(ctx) : 0.0f) + extraPitch;
        float rollDegrees = (this.roll != null ? this.roll.get(ctx) : 0.0f) + extraRoll;

        if (this.jitter != null || this.randomRoll != null)
        {
            long seed = seed(ctx, this.fixed);
            int draw = SALT + shot * DRAWS;

            float wobble = this.jitter != null ? this.jitter.get(ctx) : 0.0f;
            if (wobble > 0.0f)
            {
                yawDegrees += (unit(seed, draw) * 2.0f - 1.0f) * wobble;
                pitchDegrees += (unit(seed, draw + 1) * 2.0f - 1.0f) * wobble;
            }

            float spin = this.randomRoll != null ? this.randomRoll.get(ctx) : 0.0f;
            if (spin > 0.0f) rollDegrees += unit(seed, draw + 2) * spin;
        }

        return new Pose(turn(base, yawDegrees, pitchDegrees), rollDegrees, this.tilt);
    }

    /**
     * The heading with authored offsets but no wobble: a volley's lattice frame, so jitter moves each
     * shot rather than the whole pattern.
     */
    @Nullable
    public Vector3d heading(AbilityContext ctx, @Nullable Vector3d at)
    {
        return turn(base(ctx, at),
            this.yaw != null ? this.yaw.get(ctx) : 0.0,
            this.pitch != null ? this.pitch.get(ctx) : 0.0);
    }

    // ======================== DRAWS ========================
    /**
     * Hash seed from the cast id and program counter, plus the tick unless {@code fixed}. Shared with
     * {@code Volley}. The pc keeps two spawns in one cast distinct and is stable across a park.
     */
    public static long seed(AbilityContext ctx, boolean fixed)
    {
        long cast = ctx.cast().castId;
        long run = fixed ? cast : cast * 31L + ctx.tick();
        return run * 1315423911L + ctx.pc;
    }

    /** A float in {@code [0, 1)} from a seed and an index (SplitMix-style finaliser). */
    public static float unit(long seed, int index)
    {
        long h = seed * 0x9E3779B97F4A7C15L + (index + 1L) * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (h >>> 40) / (float) (1 << 24);
    }

    @Nullable
    private Vector3d base(AbilityContext ctx, @Nullable Vector3d at)
    {
        return switch (this.from)
        {
            // Engine zero yaw/pitch.
            case FROM_WORLD -> new Vector3d(0.0, 0.0, -1.0);
            case FROM_FLAT -> flatten(Aim.direction(ctx));
            case FROM_TARGET -> towards(ctx, at);
            default -> Aim.direction(ctx);
        };
    }

    @Nullable
    private static Vector3d flatten(@Nullable Vector3d look)
    {
        if (look == null) return null;

        Vector3d flat = new Vector3d(look.x, 0.0, look.z);
        // Straight up/down has no level version; keep the look.
        return flat.lengthSquared() < 1.0e-9 ? look : flat.normalize();
    }

    /** From the spawn point to the subject's middle; silently the caster's look when there is none. */
    @Nullable
    private static Vector3d towards(AbilityContext ctx, @Nullable Vector3d at)
    {
        Ref<EntityStore> subject = Subject.Target.resolve(ctx);
        if (at == null || subject == null || !subject.isValid()) return Aim.direction(ctx);

        TransformComponent transform = ctx.getStore().getComponent(subject, TransformComponent.getComponentType());
        if (transform == null) return Aim.direction(ctx);

        Vector3d to = new Vector3d(transform.getPosition());
        ModelComponent model = ctx.getStore().getComponent(subject, ModelComponent.getComponentType());
        if (model != null) to.add(0.0, model.getModel().getEyeHeight(subject, ctx.getStore()) * 0.5, 0.0);

        to.sub(at);
        return to.lengthSquared() < 1.0e-9 ? Aim.direction(ctx) : to.normalize();
    }

    /**
     * Turns a heading by the offsets in the angle domain (compass yaw, not rotation about the camera's
     * right vector), so a fan does not narrow as the caster looks up.
     */
    @Nullable
    private static Vector3d turn(@Nullable Vector3d base, double yawDegrees, double pitchDegrees)
    {
        if (base == null) return null;
        if (yawDegrees == 0.0 && pitchDegrees == 0.0) return base;

        double length = base.length();
        if (length < 1.0e-9) return base;

        // atan2(-x, -z): the engine's yaw, matching Aim.rotationOf.
        double yaw = Math.atan2(-base.x / length, -base.z / length) - Math.toRadians(yawDegrees);
        double pitch = Math.asin(Math.max(-1.0, Math.min(1.0, base.y / length))) + Math.toRadians(pitchDegrees);
        pitch = Math.max(-PITCH_LIMIT, Math.min(PITCH_LIMIT, pitch));

        double flat = Math.cos(pitch);
        return new Vector3d(-flat * Math.sin(yaw), Math.sin(pitch), -flat * Math.cos(yaw));
    }

    // ======================== APPLICATION ========================
    /**
     * Writes a pose: head in full (what directional behaviour reads), body yaw and roll only unless tilted
     * (what the model is drawn with).
     */
    public static void apply(Pose pose, Rotation3f head, Rotation3f body)
    {
        if (pose.heading() != null) Aim.rotationOf(pose.heading(), head);

        float roll = (float) Math.toRadians(pose.roll());
        head.setRoll(roll);

        body.setYaw(head.yaw());
        body.setRoll(roll);
        if (pose.tilt()) body.setPitch(head.pitch());
    }
}
