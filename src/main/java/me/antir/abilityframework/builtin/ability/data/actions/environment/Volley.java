package me.antir.abilityframework.builtin.ability.data.actions.environment;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Parking;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Facing;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Sweep;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * {@link Spawn} in a loop with a pose per shot and an optional clock: a fan, a lattice or a ring.
 * Every shot goes through {@code Spawn.place}, so it is the same entity a single spawn makes.
 *
 * <pre>
 * { "Volley": { "Construct": "#Dismantle", "Rows": 3, "Columns": 3,
 *               "Spread": 14, "Rise": 10, "Stagger": 0.1, "StaggerBy": "Row",
 *               "At": { "Look": { "Range": "@Reach" } },
 *               "Set": { "Damage": "34 + 2.5 * Level" } } }
 *
 * { "Volley": { "Construct": "#Divine_Dog", "Ring": { "Count": 6, "Radius": 4, "Face": "Out" },
 *               "Group": "Hounds", "Cap": 6, "OnCap": "ReplaceOldest" } }
 * </pre>
 *
 * <ul>
 * <li>Shared keys ({@code Construct}, {@code Set}, {@code At}, {@code Facing}, {@code Group},
 *     {@code Cap}, {@code OnCap}, {@code State}, {@code Carry}) mean what they mean on {@code Spawn}.
 *     {@code Into} is refused: reach a volley's shots through its {@code Group}.</li>
 * <li>{@code "Rows"} x {@code "Columns"} grid. {@code "Spread"}/{@code "Rise"}: angular fan in total
 *     degrees across columns/rows (shots diverge). {@code "Spacing"} {@code Right}/{@code Up}/
 *     {@code Forward}: positional offsets in blocks (shots stay parallel). Either or both.</li>
 * <li>A fan turns each shot's head; the construct only flies that way if it launches with
 *     {@code Travel: { Aim: "Self" }}. Spacing needs no construct cooperation.</li>
 * <li>{@code "Ring"}: {@code Count}, {@code Radius}, {@code Arc} (default 360, a full turn closes),
 *     {@code Start}, {@code Plane} ({@code Flat} or {@code Aim}), {@code Face} ({@code Base},
 *     {@code Out}, {@code In}). Replaces the grid.</li>
 * <li>{@code "RollStep"}, {@code "RandomRoll"}, {@code "Jitter"}: hashed from the cast and shot
 *     index, not an RNG, so nothing persists across the park. {@code "Fixed"} pins them to the cast
 *     so a repeating pulse cuts the same angles.</li>
 * <li>{@code "Stagger"} (seconds), {@code "StaggerBy"} ({@code Shot}, {@code Row}, {@code Column}),
 *     {@code "Interruptable"}: the volley parks between waves, re-resolving {@code At} each wave so a
 *     barrage tracks the crosshair. The wave count is fixed at start; the lattice is re-read per
 *     wave, so {@code Rows}/{@code Columns} should not change mid-cast.</li>
 * </ul>
 */
public class Volley implements IAction
{
    /**
     * The {@link Parking} face of a staggered volley. Separate because the compiler refuses any
     * {@code Parking} type inside nested blocks ({@code ForEach}, marker reactions), and an unstaggered
     * volley must still be allowed there.
     */
    final class Timed implements Parking
    {
        @Override
        public void execute(AbilityContext ctx) {
            Volley.this.execute(ctx);
        }

        @Override
        public void advance(AbilityContext ctx) {
            Volley.this.wave(ctx);
        }
    }

    private static final int BY_SHOT = 0;
    private static final int BY_ROW = 1;
    private static final int BY_COLUMN = 2;

    /** Flat on the ground; angle zero is straight ahead. */
    private static final int PLANE_FLAT = 0;
    /** A wheel across the aim; angle zero is up. */
    private static final int PLANE_AIM = 1;

    private static final int FACE_BASE = 0;
    private static final int FACE_OUT = 1;
    private static final int FACE_IN = 2;

    /** An arc this close to a full turn closes, so the last shot does not double the first. */
    private static final float FULL_TURN = 359.9f;

    /** Keeps the roll draw off the jitter's {@code 2n}/{@code 2n+1} indices, so they do not correlate. */
    private static final int ROLL_SALT = 0x5F5E;

    private final int def;

    private final int[] setSlots;
    private final Value[] setValues;

    private final Placement at;
    private final Facing facing;

    private final int group;
    @Nullable
    private final Value cap;
    private final int onCap;

    // ---- the grid ----
    private final Value rows;
    private final Value columns;
    @Nullable
    private final Value spread;
    @Nullable
    private final Value rise;
    @Nullable
    private final Value spacingRight;
    @Nullable
    private final Value spacingUp;
    @Nullable
    private final Value spacingForward;

    // ---- the ring, when there is one ----
    @Nullable
    private final Value ringCount;
    @Nullable
    private final Value ringRadius;
    @Nullable
    private final Value ringArc;
    @Nullable
    private final Value ringStart;
    private final int ringPlane;
    private final int ringFace;

    // ---- per-shot roll and wobble ----
    @Nullable
    private final Value rollStep;
    @Nullable
    private final Value randomRoll;
    @Nullable
    private final Value jitter;
    private final boolean fixed;

    // ---- the clock ----
    @Nullable
    private final Value stagger;
    private final int staggerBy;
    private final boolean interruptable;

    private final boolean carries;
    @Nullable
    private final String bornState;

    private Volley(int def, int[] setSlots, Value[] setValues, Placement at, Facing facing, int group,
                   @Nullable Value cap, int onCap, Value rows, Value columns, @Nullable Value spread,
                   @Nullable Value rise, @Nullable Value spacingRight, @Nullable Value spacingUp,
                   @Nullable Value spacingForward, @Nullable Value ringCount, @Nullable Value ringRadius,
                   @Nullable Value ringArc, @Nullable Value ringStart, int ringPlane, int ringFace,
                   @Nullable Value rollStep, @Nullable Value randomRoll, @Nullable Value jitter,
                   boolean fixed, @Nullable Value stagger, int staggerBy, boolean interruptable,
                   boolean carries, @Nullable String bornState)
    {
        this.bornState = bornState;
        this.def = def;
        this.setSlots = setSlots;
        this.setValues = setValues;
        this.at = at;
        this.facing = facing;
        this.group = group;
        this.cap = cap;
        this.onCap = onCap;
        this.carries = carries;
        this.rows = rows;
        this.columns = columns;
        this.spread = spread;
        this.rise = rise;
        this.spacingRight = spacingRight;
        this.spacingUp = spacingUp;
        this.spacingForward = spacingForward;
        this.ringCount = ringCount;
        this.ringRadius = ringRadius;
        this.ringArc = ringArc;
        this.ringStart = ringStart;
        this.ringPlane = ringPlane;
        this.ringFace = ringFace;
        this.rollStep = rollStep;
        this.randomRoll = randomRoll;
        this.jitter = jitter;
        this.fixed = fixed;
        this.stagger = stagger;
        this.staggerBy = staggerBy;
        this.interruptable = interruptable;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        int def = Spawn.construct(body, config, out);
        if (def < 0) return;

        Spawn.Overrides set = Spawn.overrides(config, def, out);
        if (Bson.has(config, "Into"))
        {
            out.error("Into", "is a single spawn's ref and a volley makes several; a later beat"
                + " reaches a volley's shots through its Group");
        }
        BsonDocument ring = Bson.doc(config, "Ring");
        BsonDocument spacing = Bson.doc(config, "Spacing");

        Volley volley = new Volley(def, set.slots(), set.values(),
            Placement.compile(Bson.get(config, "At"), out),
            Facing.compile(Bson.get(config, "Facing"), out),
            Spawn.group(config), Spawn.cap(config, out), Spawn.onCap(config),

            out.value(Bson.get(config, "Rows"), "Rows", 1.0f),
            out.value(Bson.get(config, "Columns"), "Columns", 1.0f),
            optional(config, "Spread", out), optional(config, "Rise", out),
            optional(spacing, "Right", "Spacing.Right", out),
            optional(spacing, "Up", "Spacing.Up", out),
            optional(spacing, "Forward", "Spacing.Forward", out),

            ring != null ? out.value(Bson.get(ring, "Count"), "Ring.Count", 1.0f) : null,
            ring != null ? out.value(Bson.get(ring, "Radius"), "Ring.Radius", 3.0f) : null,
            ring != null ? out.value(Bson.get(ring, "Arc"), "Ring.Arc", 360.0f) : null,
            ring != null ? out.value(Bson.get(ring, "Start"), "Ring.Start", 0.0f) : null,
            plane(ring, out), face(ring, out),

            optional(config, "RollStep", out), optional(config, "RandomRoll", out),
            optional(config, "Jitter", out), Bson.bool(config, "Fixed", false),

            optional(config, "Stagger", out), staggerBy(config, out),
            Bson.bool(config, "Interruptable", false), Spawn.carries(config),
            Spawn.bornState(config));

        int pc = out.emit(volley.stagger != null ? volley.new Timed() : volley);
        out.tag(pc, Bson.str(entry, "Tag", ""));
    }

    @Nullable
    private static Value optional(@Nullable BsonDocument config, String key, AbilityCompile out) {
        return optional(config, key, key, out);
    }

    @Nullable
    private static Value optional(@Nullable BsonDocument config, String key, String where, AbilityCompile out)
    {
        return Bson.has(config, key) ? out.value(Bson.get(config, key), where, 0.0f) : null;
    }

    private static int staggerBy(BsonDocument config, AbilityCompile out)
    {
        String named = Bson.str(config, "StaggerBy", "Shot");
        return switch (named)
        {
            case "Shot" -> BY_SHOT;
            case "Row", "Wave" -> BY_ROW;
            case "Column" -> BY_COLUMN;
            default ->
            {
                out.error("StaggerBy", "'" + named + "' is not a wave; write \"Shot\" (the default,"
                    + " one construct at a time), \"Row\" for a wave per row, or \"Column\"");
                yield BY_SHOT;
            }
        };
    }

    private static int plane(@Nullable BsonDocument ring, AbilityCompile out)
    {
        if (ring == null) return PLANE_FLAT;

        String named = Bson.str(ring, "Plane", "Flat");
        if ("Flat".equalsIgnoreCase(named) || "Ground".equalsIgnoreCase(named)) return PLANE_FLAT;
        if ("Aim".equalsIgnoreCase(named) || "Wheel".equalsIgnoreCase(named)) return PLANE_AIM;

        out.error("Ring.Plane", "'" + named + "' is not a plane; write \"Flat\" (the default: a ring"
            + " on the ground) or \"Aim\" for a wheel standing across the look");
        return PLANE_FLAT;
    }

    private static int face(@Nullable BsonDocument ring, AbilityCompile out)
    {
        if (ring == null) return FACE_BASE;

        String named = Bson.str(ring, "Face", "Base");
        if ("Base".equalsIgnoreCase(named) || "Aim".equalsIgnoreCase(named)) return FACE_BASE;
        if ("Out".equalsIgnoreCase(named)) return FACE_OUT;
        if ("In".equalsIgnoreCase(named)) return FACE_IN;

        out.error("Ring.Face", "'" + named + "' is not a facing; write \"Base\" (the default: every"
            + " shot keeps the volley's own facing), \"Out\" or \"In\"");
        return FACE_BASE;
    }

    // ======================== THE PLAN ========================
    /**
     * One volley's resolved shape. Re-read per wave (a park's only durable state is its schedule);
     * the schedule pins the wave count.
     */
    private record Plan(boolean ring, int rows, int columns, int shots, int waves,
                        float spread, float rise, double right, double up, double forward,
                        float radius, float arc, float start,
                        float rollStep, float randomRoll, float jitter) {}

    /** @param staggered without a clock the whole volley is one wave, whatever {@code StaggerBy} says */
    private Plan plan(AbilityContext ctx, boolean staggered)
    {
        boolean isRing = this.ringCount != null;
        int rows = isRing ? 1 : Math.max(1, Math.round(this.rows.get(ctx)));
        int columns = isRing ? 1 : Math.max(1, Math.round(this.columns.get(ctx)));
        int shots = isRing ? Math.max(1, Math.round(this.ringCount.get(ctx))) : rows * columns;

        // A ring always staggers one shot at a time.
        int waves = !staggered ? 1 : switch (isRing ? BY_SHOT : this.staggerBy)
        {
            case BY_ROW -> rows;
            case BY_COLUMN -> columns;
            default -> shots;
        };

        return new Plan(isRing, rows, columns, shots, waves,
            this.spread != null ? this.spread.get(ctx) : 0.0f,
            this.rise != null ? this.rise.get(ctx) : 0.0f,
            this.spacingRight != null ? this.spacingRight.get(ctx) : 0.0,
            this.spacingUp != null ? this.spacingUp.get(ctx) : 0.0,
            this.spacingForward != null ? this.spacingForward.get(ctx) : 0.0,
            isRing ? this.ringRadius.get(ctx) : 0.0f,
            isRing ? this.ringArc.get(ctx) : 0.0f,
            isRing ? this.ringStart.get(ctx) : 0.0f,
            this.rollStep != null ? this.rollStep.get(ctx) : 0.0f,
            this.randomRoll != null ? this.randomRoll.get(ctx) : 0.0f,
            this.jitter != null ? this.jitter.get(ctx) : 0.0f);
    }

    private int waveOf(Plan plan, int shot)
    {
        if (plan.waves() <= 1) return 0;
        if (plan.ring()) return shot;

        return switch (this.staggerBy)
        {
            case BY_ROW -> shot / plan.columns();
            case BY_COLUMN -> shot % plan.columns();
            default -> shot;
        };
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        ConstructEntityDefinition definition = ConstructEntityRegistry.of(this.def);
        if (definition == null) return;
        if (!(ctx.getStore() instanceof CommandBuffer<EntityStore> commandBuffer)) return;

        int staggerTicks = this.stagger != null ? ctx.ticks(this.stagger.get(ctx)) : 0;
        Plan plan = plan(ctx, staggerTicks > 0);
        fire(ctx, commandBuffer, definition, plan, 0);

        if (staggerTicks <= 0 || plan.waves() <= 1)
        {
            // The whole volley fired this tick, so this is the last wave.
            Spawn.take(ctx, Spawn.carry(this.carries, definition));
            return;
        }

        // The runner re-armed startTick, so the owed wave is (nextPulseTick - startTick) / pulseTicks.
        AbilityCast.Duration schedule = ctx.duration();
        long now = ctx.tick();
        schedule.pulseTicks = staggerTicks;
        schedule.nextPulseTick = now + staggerTicks;
        schedule.endTick = now + (long) staggerTicks * (plan.waves() - 1);
        schedule.interruptable = this.interruptable;
        ctx.park();
    }

    /** One tick of a staggered volley: fires whatever waves the clock now owes. */
    void wave(AbilityContext ctx)
    {
        AbilityCast.Duration schedule = ctx.duration();
        long tick = ctx.tick();
        schedule.fraction = schedule.clockFraction(tick);

        int step = Math.max(1, schedule.pulseTicks);
        if (tick < schedule.nextPulseTick) return;

        ConstructEntityDefinition definition = ConstructEntityRegistry.of(this.def);
        if (definition == null || !(ctx.getStore() instanceof CommandBuffer<EntityStore> commandBuffer))
        {
            ctx.run();
            return;
        }

        Plan plan = plan(ctx, true);
        int wave = (int) ((schedule.nextPulseTick - schedule.startTick) / step);

        // A loop: skipped ticks catch up, and a stagger may be shorter than a tick.
        while (wave < plan.waves() && tick >= schedule.nextPulseTick)
        {
            fire(ctx, commandBuffer, definition, plan, wave);
            schedule.nextPulseTick += step;
            wave++;
        }
        if (wave < plan.waves()) return;

        // Every shot got a copy of the carry; the caster pays once, after the last wave.
        Spawn.take(ctx, Spawn.carry(this.carries, definition));
        ctx.run();
    }

    private void fire(AbilityContext ctx, CommandBuffer<EntityStore> commandBuffer,
                      ConstructEntityDefinition definition, Plan plan, int wave)
    {
        int size = 0;
        for (int shot = 0; shot < plan.shots(); shot++)
        {
            if (waveOf(plan, shot) == wave) size++;
        }
        if (size == 0) return;

        // Resolved per wave so a barrage tracks the crosshair.
        Vector3d origin = this.at.resolve(ctx);
        if (origin == null) return;

        if (!Spawn.makeRoom(ctx, commandBuffer, this.group,
            this.cap != null ? Math.round(this.cap.get(ctx)) : 0, this.onCap, size)) return;

        // The lattice frame and the heading the fan is measured from.
        Vector3d frame = this.facing.heading(ctx, origin);
        long seed = Facing.seed(ctx, this.fixed);

        // Local scratch: compiled actions are shared across casters, so no per-shot state on fields.
        float[] angles = new float[2];

        for (int shot = 0; shot < plan.shots(); shot++)
        {
            if (waveOf(plan, shot) != wave) continue;

            Vector3d at = new Vector3d(origin);
            if (plan.ring()) ring(plan, shot, at, frame, angles);
            else grid(plan, shot, at, frame, angles);

            float yaw = angles[0];
            float pitch = angles[1];

            float wobble = plan.jitter();
            if (wobble > 0.0f)
            {
                yaw += (Facing.unit(seed, shot * 2) * 2.0f - 1.0f) * wobble;
                pitch += (Facing.unit(seed, shot * 2 + 1) * 2.0f - 1.0f) * wobble;
            }

            float roll = plan.rollStep() * shot;
            if (plan.randomRoll() > 0.0f) roll += Facing.unit(seed, shot + ROLL_SALT) * plan.randomRoll();

            Spawn.place(ctx, commandBuffer, definition, at,
                this.facing.pose(ctx, origin, yaw, pitch, roll, shot),
                Spawn.stamp(ctx, definition, this.setSlots, this.setValues), this.group, Sweep.NONE,
                Spawn.carry(this.carries, definition), this.bornState, 0);
        }
        ctx.worked = true;
    }

    /**
     * @param at     moved to where this shot lands
     * @param angles receives the yaw and pitch offsets, in degrees
     */
    private static void grid(Plan plan, int shot, Vector3d at, @Nullable Vector3d look, float[] angles)
    {
        int column = shot % plan.columns();
        int row = shot / plan.columns();

        angles[0] = plan.columns() > 1
            ? plan.spread() * (column / (float) (plan.columns() - 1) - 0.5f) : 0.0f;
        // Row zero is the bottom, so a stagger by row climbs.
        angles[1] = plan.rows() > 1
            ? plan.rise() * (row / (float) (plan.rows() - 1) - 0.5f) : 0.0f;

        double right = plan.right() * (column - (plan.columns() - 1) / 2.0);
        double up = plan.up() * (row - (plan.rows() - 1) / 2.0);
        double forward = plan.forward() * (row - (plan.rows() - 1) / 2.0);
        if (right != 0.0 || up != 0.0 || forward != 0.0) Placement.shift(at, look, forward, up, right);
    }

    private void ring(Plan plan, int shot, Vector3d at, @Nullable Vector3d look, float[] angles)
    {
        // A full turn divides by the count (no duplicate at 360); a partial arc divides by the gaps
        // so its ends land on Start and Start+Arc.
        boolean closed = Math.abs(plan.arc()) >= FULL_TURN;
        float step = closed ? plan.arc() / plan.shots()
            : (plan.shots() > 1 ? plan.arc() / (plan.shots() - 1) : 0.0f);
        float degrees = plan.start() + step * shot;
        double angle = Math.toRadians(degrees);

        double sin = Math.sin(angle);
        double cos = Math.cos(angle);

        if (this.ringPlane == PLANE_FLAT)
        {
            // Clockwise from above, matching a positive Facing.Yaw.
            Placement.shift(at, look, plan.radius() * cos, 0.0, plan.radius() * sin);
            angles[0] = turnedFlat(degrees);
            angles[1] = 0.0f;
            return;
        }

        Placement.shift(at, look, 0.0, plan.radius() * cos, plan.radius() * sin);
        // In the wheel plane, outward is a quarter turn scaled by each component.
        angles[0] = turned((float) (90.0 * sin));
        angles[1] = turned((float) (90.0 * cos));
    }

    /**
     * A flat ring's facing. Inward is the bearing plus half a turn; negating it (as
     * {@link #turned} does for the wheel plane) would mirror the front and back shots outward.
     */
    private float turnedFlat(float outward)
    {
        return switch (this.ringFace)
        {
            case FACE_OUT -> outward;
            case FACE_IN -> outward + 180.0f;
            default -> 0.0f;
        };
    }

    /** Wheel plane: outward has yaw and pitch components, so negating both reverses it. */
    private float turned(float outward)
    {
        return switch (this.ringFace)
        {
            case FACE_OUT -> outward;
            case FACE_IN -> -outward;
            default -> 0.0f;
        };
    }

}
