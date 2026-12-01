package me.antir.abilityframework.builtin.ability.data.constructEntity;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Where a spawn lands.
 *
 * <pre>
 * "At": "Caster"
 * "At": "Target"
 * "At": "Hit"
 * "At": "Block"
 * "At": { "Look": { "Range": 12, "Pierce": 3, "Backoff": 1, "Clearance": 2 } }
 * "At": { "Look": { "Range": "@Reach" }, "Offset": { "Up": 1.5 } }
 * "At": { "Offset": { "Forward": "@Radius * 0.55", "Flat": true } }
 * </pre>
 *
 * <ul>
 * <li>{@code Offset}: {@code Forward}/{@code Up}/{@code Right} in the looker's frame; {@code Right} is
 *     always levelled, {@code Flat} levels {@code Forward} too (placements with a floor).</li>
 * <li>{@code Look} walks the look ray instead of taking the point at {@code Range}:
 *     <ul>
 *     <li>{@code Pierce}: max consecutive solid blocks passed through (separate walls don't add up).</li>
 *     <li>{@code Backoff}: blocks to step back from a run too thick to pass.</li>
 *     <li>{@code Clearance}: blocks of air needed at the landing (lands on the ground, not in it).</li>
 *     </ul></li>
 * <li>{@code From}: {@code "Target"} bases a Look-less offset on the subject instead of the caster.</li>
 * </ul>
 */
public final class Placement
{
    private static final int AT_CASTER = 0;
    private static final int AT_TARGET = 1;
    private static final int AT_LOOK = 2;
    private static final int AT_HIT = 3;
    private static final int AT_BLOCK = 4;

    /** The default: on the caster. */
    public static final Placement CASTER = new Placement(AT_CASTER, null, 0, 0, 0, null, null, null, false);

    /** On the per-victim subject; the default for presentation verbs pointed at a target. */
    public static final Placement TARGET = new Placement(AT_TARGET, null, 0, 0, 0, null, null, null, false);

    /**
     * Where the sweep met the subject (rays, selectors), silently falling back to the subject itself
     * (spheres have no hit point).
     */
    public static final Placement HIT = new Placement(AT_HIT, null, 0, 0, 0, null, null, null, false);

    /**
     * The current block-loop cell: horizontally centred, on its floor (so a teleport stands where the
     * block was). Null outside a block loop, deliberately not falling back to the caster.
     */
    public static final Placement BLOCK = new Placement(AT_BLOCK, null, 0, 0, 0, null, null, null, false);

    private final int mode;

    /** Null outside {@link #AT_LOOK}. */
    @Nullable
    private final Value range;

    private final int pierce;
    private final int backoff;
    private final int clearance;

    @Nullable
    private final Value offsetForward;
    @Nullable
    private final Value offsetUp;
    @Nullable
    private final Value offsetRight;

    /** {@code Forward} measured along the levelled look. */
    private final boolean flat;

    private Placement(int mode, @Nullable Value range, int pierce, int backoff, int clearance,
                      @Nullable Value offsetForward, @Nullable Value offsetUp, @Nullable Value offsetRight,
                      boolean flat)
    {
        this.flat = flat;
        this.mode = mode;
        this.range = range;
        this.pierce = pierce;
        this.backoff = backoff;
        this.clearance = clearance;
        this.offsetForward = offsetForward;
        this.offsetUp = offsetUp;
        this.offsetRight = offsetRight;
    }

    // ======================== AUTHORING ========================
    public static Placement compile(@Nullable BsonValue authored, AbilityCompile out)
    {
        if (authored == null || authored.isNull()) return CASTER;

        String named = Bson.asString(authored);
        if (named != null)
        {
            if ("Caster".equalsIgnoreCase(named)) return CASTER;
            if ("Target".equalsIgnoreCase(named)) return TARGET;
            if ("Hit".equalsIgnoreCase(named)) return HIT;
            if ("Block".equalsIgnoreCase(named)) return BLOCK;

            out.error("At", "'" + named + "' is not a placement; write \"Caster\", \"Target\","
                + " \"Hit\", \"Block\", or an object with a Look");
            return CASTER;
        }

        BsonDocument config = Bson.asDoc(authored);
        BsonDocument look = Bson.doc(config, "Look");
        BsonDocument offset = Bson.doc(config, "Offset");

        Value forward = offset != null && Bson.has(offset, "Forward")
            ? out.value(Bson.get(offset, "Forward"), "Offset.Forward", 0.0f) : null;
        Value up = offset != null && Bson.has(offset, "Up")
            ? out.value(Bson.get(offset, "Up"), "Offset.Up", 0.0f) : null;
        Value right = offset != null && Bson.has(offset, "Right")
            ? out.value(Bson.get(offset, "Right"), "Offset.Right", 0.0f) : null;
        boolean flat = Bson.bool(offset, "Flat", false);

        if (look == null)
        {
            int mode = "Target".equalsIgnoreCase(Bson.str(config, "From", "Caster")) ? AT_TARGET : AT_CASTER;
            return new Placement(mode, null, 0, 0, 0, forward, up, right, flat);
        }

        return new Placement(AT_LOOK,
            out.value(Bson.get(look, "Range"), "Look.Range", 8.0f),
            Math.max(0, Bson.i(look, "Pierce", 0)),
            Math.max(0, Bson.i(look, "Backoff", 1)),
            Math.max(0, Bson.i(look, "Clearance", 1)),
            forward, up, right, flat);
    }

    // ======================== RESOLUTION ========================
    /** Null when there is nothing to place it against. */
    @Nullable
    public Vector3d resolve(AbilityContext ctx)
    {
        Vector3d at = switch (this.mode)
        {
            case AT_TARGET -> positionOf(ctx, Subject.Target.resolve(ctx));
            case AT_LOOK -> walk(ctx);
            case AT_HIT -> ctx.hasHit()
                ? new Vector3d(ctx.hitX(), ctx.hitY(), ctx.hitZ())
                : positionOf(ctx, Subject.Target.resolve(ctx));
            case AT_BLOCK -> ctx.hasBlock()
                ? new Vector3d(ctx.blockX() + 0.5, ctx.blockY(), ctx.blockZ() + 0.5)
                : null;
            default -> positionOf(ctx, ctx.getCasterRef());
        };
        if (at == null) return null;

        return offset(ctx, at);
    }

    @Nullable
    private static Vector3d positionOf(AbilityContext ctx, @Nullable Ref<EntityStore> entity)
    {
        if (entity == null || !entity.isValid()) return null;

        TransformComponent transform = ctx.getStore().getComponent(entity, TransformComponent.getComponentType());
        return transform != null ? new Vector3d(transform.getPosition()) : null;
    }

    private Vector3d offset(AbilityContext ctx, Vector3d at)
    {
        if (this.offsetForward == null && this.offsetUp == null && this.offsetRight == null) return at;

        Vector3d look = Aim.direction(ctx);
        // Looking straight up levels to null, and shift() then applies only Up.
        if (this.flat) look = level(look);

        return shift(at, look,
            this.offsetForward != null ? this.offsetForward.get(ctx) : 0.0,
            this.offsetUp != null ? this.offsetUp.get(ctx) : 0.0,
            this.offsetRight != null ? this.offsetRight.get(ctx) : 0.0);
    }

    /**
     * A look with its pitch removed, renormalised; null when no horizontal part is left. Public so other
     * caster-frame code shares one notion of {@code Flat}.
     */
    @Nullable
    public static Vector3d level(@Nullable Vector3d look)
    {
        if (look == null) return null;

        double length = Math.sqrt(look.x * look.x + look.z * look.z);
        return length > 1.0e-6 ? new Vector3d(look.x / length, 0.0, look.z / length) : null;
    }

    /**
     * Moves a point in the frame of whoever is looking along {@code look} (shared with volley lattices).
     *
     * @param look the frame's heading; null applies only {@code up}
     */
    public static Vector3d shift(Vector3d at, @Nullable Vector3d look, double forward, double up, double right)
    {
        if (up != 0.0) at.add(0.0, up, 0.0);
        if (look == null || (forward == 0.0 && right == 0.0)) return at;

        if (forward != 0.0) at.add(look.x * forward, look.y * forward, look.z * forward);
        if (right != 0.0)
        {
            // Levelled, so a flanking offset does not swing under the caster when they look down.
            double length = Math.sqrt(look.x * look.x + look.z * look.z);
            if (length > 1.0e-6) at.add(-look.z / length * right, 0.0, look.x / length * right);
        }
        return at;
    }

    /**
     * Walks the look ray over the block grid (not a physics raycast, so slabs and fences count as whole
     * solid cells), honouring pierce, backoff and clearance.
     */
    @Nullable
    private Vector3d walk(AbilityContext ctx)
    {
        Vector3d origin = Aim.origin(ctx);
        Vector3d direction = Aim.direction(ctx);
        if (origin == null || direction == null) return null;

        double range = this.range != null ? this.range.get(ctx) : 8.0;
        if (range <= 0.0) return origin;

        Vector3d cursor = new Vector3d();
        Vector3d lastOpen = new Vector3d(origin);
        int run = 0;

        // A third of a block: fine enough not to step over a thin diagonal.
        double step = 1.0 / 3.0;
        for (double travelled = step; travelled <= range; travelled += step)
        {
            cursor.set(origin).add(direction.x * travelled, direction.y * travelled, direction.z * travelled);

            if (!Blocks.isSolid(ctx.world(), (int) Math.floor(cursor.x),
                (int) Math.floor(cursor.y), (int) Math.floor(cursor.z)))
            {
                run = 0;
                lastOpen.set(cursor);
                continue;
            }

            // Solid run measured in blocks (steps * step length).
            run++;
            if (run * step <= this.pierce) continue;

            // Too thick: back off from where the run began, not where the walk noticed it.
            return backOff(origin, direction, lastOpen);
        }

        return clear(ctx, lastOpen.equals(origin) ? cursor : lastOpen);
    }

    private Vector3d backOff(Vector3d origin, Vector3d direction, Vector3d lastOpen)
    {
        if (this.backoff <= 0) return new Vector3d(lastOpen);

        Vector3d out = new Vector3d(lastOpen);
        out.sub(direction.x * this.backoff, direction.y * this.backoff, direction.z * this.backoff);
        // Never behind the caster when a wall is right at their face.
        return out.distanceSquared(origin) < 0.25 ? new Vector3d(lastOpen) : out;
    }

    /**
     * Lifts the landing (at most {@code clearance} blocks) until there is enough air; if none is found
     * the spawn still happens at the original spot.
     */
    private Vector3d clear(AbilityContext ctx, Vector3d at)
    {
        if (this.clearance <= 0) return at;

        int x = (int) Math.floor(at.x);
        int z = (int) Math.floor(at.z);
        int base = (int) Math.floor(at.y);

        for (int lift = 0; lift <= this.clearance; lift++)
        {
            if (!hasRoom(ctx, x, base + lift, z)) continue;
            return lift == 0 ? at : new Vector3d(at.x, base + lift, at.z);
        }
        return at;
    }

    private boolean hasRoom(AbilityContext ctx, int x, int y, int z)
    {
        for (int i = 0; i < this.clearance; i++)
        {
            if (Blocks.isSolid(ctx.world(), x, y + i, z)) return false;
        }
        return true;
    }
}
