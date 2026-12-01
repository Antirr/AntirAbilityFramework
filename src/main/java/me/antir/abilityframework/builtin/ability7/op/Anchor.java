package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.ExprException;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Where something happens: the one placement Spawn, Particle, Sound, Teleport and SwapBlock all read.
 *
 * <pre>
 * "Self" | "Owner" | "Caster" | "Target" | "Targets" | "Block"
 * { "From": "Target", "Offset": { "Forward": -1.5, "Up": 1, "Right": 0, "Flat": true } }
 * { "Look": { "Range": 12, "Pierce": 2, "PierceCost": 1, "Backoff": 1, "Clearance": 2 }, "Offset": { "Up": 1 } }
 * { "Point": { "X": "WayX", "Y": "WayY", "Z": "WayZ" } }
 * </pre>
 *
 * <ul>
 * <li>{@code Targets}: once per selected target (the caller iterates); {@code Target} the current one.</li>
 * <li>{@code Block}: the block cursor's cell ({@code AimBlock}), centred, on its floor. Unresolved (nothing
 *     happens) when the hook has no cursor.</li>
 * <li>{@code Look}: walks the caster's look from the eye in third-of-a-block steps. A solid run up to
 *     {@code Pierce} blocks thick is passed through; a thicker one stops the walk at the last open point,
 *     pulled back {@code Backoff} blocks (never behind the caster). Reaching {@code Range} in the open
 *     lands there. {@code PierceCost}: Range lost per block a passed-through run went through (0 by default, so
 *     piercing is free). {@code Clearance}: lifted until that many open blocks stand above it.</li>
 * <li>{@code Point}: a fixed spot in world blocks, each axis a formula (a saved position is three vars
 *     written from {@code PosX}/{@code PosY}/{@code PosZ}). Always resolves.</li>
 * <li>{@code Offset}: along the caster's look ({@code Forward}), up, and to its level right;
 *     {@code Flat} levels the look first.</li>
 * </ul>
 */
final class Anchor
{
    static final int SELF = 0, OWNER = 1, CASTER = 2, TARGET = 3, TARGETS = 4, BLOCK = 5, LOOK = 6, POINT = 7;

    /** Eye height above the feet, where a look starts. */
    static final double EYE = 1.6;

    final int mode;
    @Nullable
    private final Expr range;
    private final int pierce, backoff, clearance;
    private final double pierceCost;
    @Nullable
    private final Expr forward, up, right;
    private final boolean flat;
    /** X, Y, Z for {@link #POINT}; null otherwise. */
    @Nullable
    private final Expr[] point;

    private Anchor(int mode, @Nullable Expr range, int pierce, double pierceCost, int backoff, int clearance,
                   @Nullable Expr forward, @Nullable Expr up, @Nullable Expr right, boolean flat, @Nullable Expr[] point)
    {
        this.mode = mode;
        this.range = range;
        this.pierce = pierce;
        this.pierceCost = pierceCost;
        this.backoff = backoff;
        this.clearance = clearance;
        this.forward = forward;
        this.up = up;
        this.right = right;
        this.flat = flat;
        this.point = point;
    }

    static Anchor of(int mode) {
        return new Anchor(mode, null, 0, 0, 0, 0, null, null, null, false, null);
    }

    /** {@code fallback} when absent. The flat {@code Forward}/{@code Up}/{@code Right} keys some ops carry beside At are folded in by the caller. */
    static Anchor parse(Linker l, @Nullable BsonValue v, int fallback)
    {
        if (v == null || v.isNull()) return of(fallback);
        if (v.isString()) return of(named(l, v.asString().getValue(), fallback));
        if (!v.isDocument())
        {
            l.error("At is a name (Self, Owner, Caster, Target, Targets, Block) or { From, Look, Point, Offset }");
            return of(fallback);
        }
        BsonDocument d = v.asDocument();
        int mode = d.isString("From") ? named(l, d.getString("From").getValue(), fallback) : fallback;
        Expr range = null;
        int pierce = 0, backoff = 1, clearance = 1;
        double pierceCost = 0;
        if (d.isDocument("Look"))
        {
            BsonDocument look = d.getDocument("Look");
            mode = LOOK;
            range = expr(l, look.get("Range"), Expr.of(8f));
            pierce = Math.max(0, integer(look, "Pierce", 0));
            pierceCost = look.isNumber("PierceCost") ? Math.max(0, look.getNumber("PierceCost").doubleValue()) : 0;
            backoff = Math.max(0, integer(look, "Backoff", 1));
            clearance = Math.max(0, integer(look, "Clearance", 1));
        }
        Expr[] xyz = null;
        if (d.isDocument("Point"))
        {
            BsonDocument p = d.getDocument("Point");
            mode = POINT;
            xyz = new Expr[] { expr(l, p.get("X"), Expr.ZERO), expr(l, p.get("Y"), Expr.ZERO), expr(l, p.get("Z"), Expr.ZERO) };
        }
        Expr fwd = null, upward = null, side = null;
        boolean level = false;
        if (d.isDocument("Offset"))
        {
            BsonDocument o = d.getDocument("Offset");
            fwd = o.containsKey("Forward") ? expr(l, o.get("Forward"), Expr.ZERO) : null;
            upward = o.containsKey("Up") ? expr(l, o.get("Up"), Expr.ZERO) : null;
            side = o.containsKey("Right") ? expr(l, o.get("Right"), Expr.ZERO) : null;
            level = o.isBoolean("Flat") && o.getBoolean("Flat").getValue();
        }
        return new Anchor(mode, range, pierce, pierceCost, backoff, clearance, fwd, upward, side, level, xyz);
    }

    /** This anchor with flat offset keys an op carries beside its {@code At} (Spawn's Forward/Up/Right). */
    Anchor withOffset(@Nullable Expr fwd, @Nullable Expr upward, @Nullable Expr side, boolean level)
    {
        if (fwd == null && upward == null && side == null) return this;
        return new Anchor(mode, range, pierce, pierceCost, backoff, clearance, fwd != null ? fwd : forward, upward != null ? upward : up, side != null ? side : right, level || flat, point);
    }

    private static int named(Linker l, String name, int fallback)
    {
        return switch (l.text(name))
        {
            case "Self" -> SELF;
            case "Owner" -> OWNER;
            case "Caster" -> CASTER;
            case "Target" -> TARGET;
            case "Targets" -> TARGETS;
            case "Block" -> BLOCK;
            default ->
            {
                l.error("'" + name + "' is not a placement (Self, Owner, Caster, Target, Targets, Block)");
                yield fallback;
            }
        };
    }

    private static Expr expr(Linker l, @Nullable BsonValue v, Expr fallback)
    {
        if (v == null) return fallback;
        try
        {
            return l.expr(Formula.from(v), fallback);
        }
        catch (ExprException e)
        {
            l.error(e.getMessage());
            return fallback;
        }
    }

    private static int integer(BsonDocument d, String key, int fallback) {
        return d.isNumber(key) ? d.getNumber(key).intValue() : fallback;
    }

    boolean perTarget() {
        return mode == TARGETS;
    }

    /** The entity a subject mode stands on (Targets: the current target). */
    @Nullable
    Ref<EntityStore> entity(EffectContext ctx)
    {
        return switch (mode)
        {
            case OWNER -> ctx.owner;
            case CASTER -> ctx.caster;
            case TARGET, TARGETS -> ctx.target;
            case SELF -> ctx.self;
            default -> null;
        };
    }

    /** As a subject constant for ops that only understand entities; -1 for Targets. */
    int subject()
    {
        return switch (mode)
        {
            case OWNER, CASTER -> Symbol.S_OWNER;
            case TARGET -> Symbol.S_TARGET;
            case TARGETS -> -1;
            default -> Symbol.S_SELF;
        };
    }

    /**
     * The point into {@code out}; false when it does not resolve (no cursor, no such entity), which the
     * caller treats as "nothing happens" rather than the origin.
     */
    boolean resolve(EffectContext ctx, Vector3d out)
    {
        switch (mode)
        {
            case BLOCK ->
            {
                if (!ctx.hasBlock) return false;
                out.set(ctx.blockX + 0.5, ctx.blockY, ctx.blockZ + 0.5);
            }
            case LOOK ->
            {
                if (!walk(ctx, out)) return false;
            }
            case POINT -> out.set(point[0].eval(ctx), point[1].eval(ctx), point[2].eval(ctx));
            default ->
            {
                if (!ctx.position(entity(ctx), out)) return false;
            }
        }
        if (forward == null && up == null && right == null) return true;
        Vector3d look = new Vector3d();
        boolean aimed = ctx.facing(ctx.caster, look);
        if (aimed && flat)
        {
            double len = Math.sqrt(look.x * look.x + look.z * look.z);
            if (len > 1e-6) look.set(look.x / len, 0, look.z / len);
            else aimed = false;
        }
        double f = forward != null ? forward.eval(ctx) : 0, u = up != null ? up.eval(ctx) : 0, r = right != null ? right.eval(ctx) : 0;
        out.y += u;
        if (!aimed) return true;
        out.add(look.x * f, look.y * f, look.z * f);
        double len = Math.sqrt(look.x * look.x + look.z * look.z);
        // Levelled, so a flanking offset does not swing under the caster when it looks down.
        if (r != 0 && len > 1e-6) out.add(-look.z / len * r, 0, look.x / len * r);
        return true;
    }

    private boolean walk(EffectContext ctx, Vector3d out)
    {
        Vector3d origin = new Vector3d(), dir = new Vector3d();
        if (!ctx.position(ctx.caster, origin) || !ctx.facing(ctx.caster, dir)) return false;
        origin.y += EYE;
        World world = ctx.store.getExternalData().getWorld();
        double reach = range != null ? range.eval(ctx) : 8.0;
        if (reach <= 0)
        {
            out.set(origin);
            return true;
        }
        Vector3d cursor = new Vector3d(), lastOpen = new Vector3d(origin);
        int px = (int) Math.floor(origin.x), py = (int) Math.floor(origin.y), pz = (int) Math.floor(origin.z);
        // A run's thickness is counted in blocks along the axis it was entered through, so a one-block wall
        // is one thick at any angle, and a floor met at a glance is as thick as the walk has sunk into it.
        int axis = 0, first = 0, thick = 0;
        // A third of a block: fine enough not to step over a thin diagonal.
        double step = 1.0 / 3.0;
        for (double travelled = step; travelled <= reach; travelled += step)
        {
            cursor.set(origin).add(dir.x * travelled, dir.y * travelled, dir.z * travelled);
            int x = (int) Math.floor(cursor.x), y = (int) Math.floor(cursor.y), z = (int) Math.floor(cursor.z);
            int dx = x - px, dy = y - py, dz = z - pz;
            px = x;
            py = y;
            pz = z;
            if (!Blocks.isSolid(world, x, y, z))
            {
                // Out the far side of a run thin enough to pass: each block of it costs PierceCost of the reach.
                if (thick > 0) reach -= pierceCost * thick;
                thick = 0;
                lastOpen.set(cursor);
                continue;
            }
            if (thick == 0)
            {
                axis = entryAxis(dir, dx, dy, dz);
                first = axis == 0 ? x : axis == 1 ? y : z;
            }
            thick = Math.max(thick, Math.abs((axis == 0 ? x : axis == 1 ? y : z) - first) + 1);
            if (thick <= pierce) continue;
            // Too thick: back off from where the run began, not where the walk noticed it.
            out.set(lastOpen);
            if (backoff > 0)
            {
                out.sub(dir.x * backoff, dir.y * backoff, dir.z * backoff);
                if (out.distanceSquared(origin) < 0.25) out.set(lastOpen);
            }
            return true;
        }
        clear(world, lastOpen.equals(origin) ? cursor : lastOpen, out);
        return true;
    }

    /** The axis (0 X, 1 Y, 2 Z) a step crossed into a cell through: of those whose cell changed, the one the look leans on most. */
    private static int entryAxis(Vector3d dir, int dx, int dy, int dz)
    {
        boolean any = dx != 0 || dy != 0 || dz != 0;
        double ax = any && dx == 0 ? -1 : Math.abs(dir.x);
        double ay = any && dy == 0 ? -1 : Math.abs(dir.y);
        double az = any && dz == 0 ? -1 : Math.abs(dir.z);
        if (ax >= ay && ax >= az) return 0;
        return ay >= az ? 1 : 2;
    }

    private void clear(World world, Vector3d at, Vector3d out)
    {
        out.set(at);
        if (clearance <= 0) return;
        int x = (int) Math.floor(at.x), z = (int) Math.floor(at.z), base = (int) Math.floor(at.y);
        for (int lift = 0; lift <= clearance; lift++)
        {
            if (!room(world, x, base + lift, z)) continue;
            if (lift > 0) out.y = base + lift;
            return;
        }
    }

    private boolean room(World world, int x, int y, int z)
    {
        for (int i = 0; i < clearance; i++)
        {
            if (Blocks.isSolid(world, x, y + i, z)) return false;
        }
        return true;
    }
}
