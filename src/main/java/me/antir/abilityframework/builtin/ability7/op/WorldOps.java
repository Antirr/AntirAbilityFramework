package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.server.core.modules.collision.CollisionModule;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import me.antir.abilityframework.data.combat.DamageComposition;
import me.antir.abilityframework.builtin.ability.data.world.BlockDamage;
import me.antir.abilityframework.builtin.ability.data.world.BlockLedger;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.world.CarveTaps;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.antir.abilityframework.builtin.ability.data.world.CraterShape;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Orientation;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.ExprException;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.builtin.ability7.world.BlockJobs;
import me.antir.abilityframework.builtin.ability7.world.BlockShape;
import me.antir.abilityframework.builtin.ability7.world.Carve;
import me.antir.abilityframework.builtin.ability7.world.Ground;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Terrain: breaking, placing, craters, explosions and domes. Writes go straight to the world thread's
 * queue (see {@link Carve}), not through the sinks: nothing a hook reads in the same tick looks at
 * blocks, so ordering them against damage or velocity buys nothing.
 *
 * <p>Abilities never break indestructible blocks or positions a standing structure claims (a dome,
 * another domain), so a domain's cuts walk around its own walls without being told.
 */
public final class WorldOps
{
    private WorldOps() {}

    private static final ThreadLocal<BlockShape.Placed> PLACED = ThreadLocal.withInitial(BlockShape.Placed::new);
    private static final ThreadLocal<BlockShape.Placed> CUT = ThreadLocal.withInitial(BlockShape.Placed::new);
    private static final ThreadLocal<Vector3d> AT = ThreadLocal.withInitial(Vector3d::new);

    @Nullable
    static World world(EffectContext ctx) {
        return ctx.store != null ? ctx.store.getExternalData().getWorld() : null;
    }

    /** A block named in JSON, resolved lazily: the block store may still be filling when an ability links. */
    static final class BlockRef
    {
        final String name;
        private volatile int id = Integer.MIN_VALUE;

        BlockRef(String name) {
            this.name = name;
        }

        int id()
        {
            int i = id;
            if (i == Integer.MIN_VALUE) id = i = Blocks.id(name);
            return i;
        }
    }

    @Nullable
    static BlockRef block(Linker l, @Nullable String name, String key)
    {
        if (name == null) return null;
        String resolved = l.text(name);
        if (com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType.getAssetMap() != null && Blocks.id(resolved) == Integer.MIN_VALUE)
            l.error(key + ": unknown block '" + resolved + "'");
        return new BlockRef(resolved);
    }

    static int replace(Linker l, @Nullable String name)
    {
        if (name == null || "Air".equals(name)) return Carve.REPLACE_AIR;
        if ("All".equals(name)) return Carve.REPLACE_ALL;
        if ("Solid".equals(name)) return Carve.REPLACE_SOLID;
        l.error("Replace is Air, Solid or All");
        return Carve.REPLACE_AIR;
    }

    /**
     * {@code "Restore": "End"} (when the owned entity running this ends), a number of seconds, or absent
     * (permanent). Null = permanent.
     */
    record Restore(boolean onEnd, @Nullable Expr seconds) {}

    @Nullable
    static Restore restore(Linker l, @Nullable BsonValue value)
    {
        if (value == null || value.isNull()) return null;
        if (value.isString() && "End".equals(value.asString().getValue())) return new Restore(true, null);
        try
        {
            return new Restore(false, l.expr(Formula.from(value)));
        }
        catch (ExprException e)
        {
            l.error("Restore is \"End\" or seconds: " + e.getMessage());
            return null;
        }
    }

    /**
     * The job a restorable write records into. "End" outside an owned entity has nothing to end with, so
     * it falls back to {@code fallbackSeconds}.
     */
    static BlockJobs.Job job(EffectContext ctx, World world, Restore restore, int settings, float fallbackSeconds)
    {
        Ref<EntityStore> holder = restore.onEnd() && ctx.owned != null ? ctx.self : null;
        long at = Long.MAX_VALUE;
        if (holder == null)
        {
            float secs = restore.seconds() != null ? restore.seconds().eval(ctx) : fallbackSeconds;
            if (restore.onEnd()) Casts.trace("Restore: End outside an owned entity; putting it back after %.0fs", secs);
            at = ctx.now + Math.max(1L, ctx.ticks(secs));
        }
        return ctx.world().blocks.hold(world, holder, at, Integer.MAX_VALUE, settings);
    }

    static int perTick(int count, float seconds, int tps) {
        return seconds <= 0f ? Integer.MAX_VALUE : Math.max(32, (int) Math.ceil(count / Math.max(1.0, seconds * tps)));
    }

    // ======================== BreakBlocks ========================
    /** {@code "Scatter": { "Count": 12, "Radius": 20, "Below": 2 }}: the figure cut at random points and angles. */
    public static final class ScatterSpec
    {
        public static final BuilderCodec<ScatterSpec> CODEC = BuilderCodec.builder(ScatterSpec.class, ScatterSpec::new)
            .append(new KeyedCodec<>("Count", Formula.CODEC), (s, v) -> s.count = v, s -> s.count).add()
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Below", Formula.CODEC), (s, v) -> s.below = v, s -> s.below).add()
            .build();

        Formula count, radius, below;
    }

    /**
     * Breaks the blocks in a {@link BlockShape}.
     *
     * <pre>
     * { "BreakBlocks": { "Shape": { "Sphere": "Bite + 0.45 * Charge" }, "Budget": 256 } }
     * { "BreakBlocks": { "Shape": { "Blade": { "Length": 3, "Width": "Cut" }, "Roll": "Roll" }, "Budget": "Budget" } }
     * { "BreakBlocks": { "Shape": { "Sphere": 8 }, "Damage": 0.4, "Falloff": 2 } }        // cracks, no hole
     * { "BreakBlocks": { "Shape": { "Blade": { "Length": 21, "Width": 9 } },
     *                    "Scatter": { "Count": "Cuts", "Radius": "Radius" }, "Debris": 1, "Budget": 3000 } }
     * </pre>
     * {@code Budget} (0 = all): blocks per run, nearest the anchor first, so a capped carve eats outward.
     * {@code Damage} grades with the engine's block health (0..1) instead of destroying, with
     * {@code Falloff} the exponent of {@code 1 - (d/r)^curve}. {@code Quiet} (default true) skips break
     * particles and sounds; {@code Drops} (default false); {@code Fluids}: Break (default) or Keep;
     * {@code Protect: "Containers"} steps around chests. {@code Debris: n} also clears blocks left
     * hanging with at most n solid neighbours and nothing under them (thin cuts leave floaters).
     * {@code Within} keeps the carve inside a ball around the anchor and {@code Depth} stops it that many
     * blocks under the anchor's feet (0 = nothing below them), so scattered cuts stay in their domain.
     * {@code Trail: seconds} (here or in the Shape) sweeps the figure from where this op last anchored it
     * on the same owned entity, if that was at most that long ago: a fast or swung orb carves a continuous
     * tunnel instead of beads. Set it to the beat's interval or a little over (gen-4's Volume Trail).
     */
    public static final class BreakSpec implements OpSpec
    {
        public static final BuilderCodec<BreakSpec> CODEC = BuilderCodec.builder(BreakSpec.class, BreakSpec::new)
            .append(new KeyedCodec<>("Shape", BlockShape.Spec.CODEC), (s, v) -> s.shape = v, s -> s.shape).add()
            .append(new KeyedCodec<>("Budget", Formula.CODEC), (s, v) -> s.budget = v, s -> s.budget).add()
            .append(new KeyedCodec<>("Damage", Formula.CODEC), (s, v) -> s.damage = v, s -> s.damage).add()
            .append(new KeyedCodec<>("Falloff", Codec.FLOAT), (s, v) -> s.falloff = v, s -> s.falloff).add()
            .append(new KeyedCodec<>("Quiet", Codec.BOOLEAN), (s, v) -> s.quiet = v, s -> s.quiet).add()
            .append(new KeyedCodec<>("Drops", Codec.BOOLEAN), (s, v) -> s.drops = v, s -> s.drops).add()
            .append(new KeyedCodec<>("Fluids", Codec.STRING), (s, v) -> s.fluids = v, s -> s.fluids).add()
            .append(new KeyedCodec<>("Reflow", Codec.BOOLEAN), (s, v) -> s.reflow = v, s -> s.reflow).add()
            .append(new KeyedCodec<>("Protect", Codec.STRING), (s, v) -> s.protect = v, s -> s.protect).add()
            .append(new KeyedCodec<>("Debris", Codec.INTEGER), (s, v) -> s.debris = v, s -> s.debris).add()
            .append(new KeyedCodec<>("Scatter", ScatterSpec.CODEC), (s, v) -> s.scatter = v, s -> s.scatter).add()
            .append(new KeyedCodec<>("Within", Formula.CODEC), (s, v) -> s.within = v, s -> s.within).add()
            .append(new KeyedCodec<>("Depth", Formula.CODEC), (s, v) -> s.depth = v, s -> s.depth).add()
            .append(new KeyedCodec<>("Trail", Formula.CODEC), (s, v) -> s.trail = v, s -> s.trail).add()
            .build();

        BlockShape.Spec shape;
        Formula budget, damage, within, depth, trail;
        float falloff = BlockDamage.FLAT;
        boolean quiet = true, drops, reflow = true;
        String fluids, protect;
        Integer debris;
        ScatterSpec scatter;

        @Override
        public Op link(Linker l)
        {
            if (shape == null)
            {
                l.error("BreakBlocks needs a Shape");
                return ctx -> true;
            }
            BlockShape s = shape.link(l);
            if (s == null) return ctx -> true;
            boolean takeFluids = fluids == null || "Break".equals(fluids);
            if (!takeFluids && !"Keep".equals(fluids)) l.error("Fluids is Break or Keep");
            if (protect != null && !"Containers".equals(protect) && !"None".equals(protect)) l.error("Protect is None or Containers");
            Expr count = scatter != null ? l.expr(scatter.count, Expr.ONE) : null;
            Expr spread = scatter != null ? l.expr(scatter.radius, Expr.ONE) : null;
            Expr below = scatter != null ? l.optionalExpr(scatter.below) : null;
            Expr trailing = trail != null ? l.expr(trail) : s.trail();
            if (trailing != null && scatter != null) l.error("Trail sweeps one figure along its path; Scatter cuts many at random, so write one");
            return new BreakOp(s, l.expr(budget, Expr.ZERO), l.optionalExpr(damage), falloff, Carve.settings(quiet, drops),
                takeFluids, reflow, "Containers".equals(protect), debris != null ? debris : -1, count, spread, below,
                l.optionalExpr(within), l.optionalExpr(depth), trailing);
        }
    }

    record BreakOp(BlockShape shape, Expr budget, @Nullable Expr damage, float falloff, int settings, boolean fluids, boolean reflow,
                   boolean protect, int debris, @Nullable Expr count, @Nullable Expr spread, @Nullable Expr below,
                   @Nullable Expr within, @Nullable Expr depth, @Nullable Expr trail) implements Op
    {
        /**
         * Where this op last anchored its figure on the running owned entity, swapped for the new anchor;
         * null when there is no entity, no earlier run, or it was longer ago than the trail reaches.
         * Records equal by value, so the map is keyed by identity: two identical ops keep two paths.
         */
        @Nullable
        private double[] previous(EffectContext ctx, BlockShape.Placed p)
        {
            if (trail == null || ctx.owned == null) return null;
            if (ctx.owned.trails == null) ctx.owned.trails = new java.util.IdentityHashMap<>();
            double[] last = ctx.owned.trails.get(this);
            double[] from = null;
            if (last != null && ctx.now - (long) last[3] <= Math.max(1L, ctx.ticks(trail.eval(ctx)))) from = new double[] { last[0], last[1], last[2] };
            if (last == null) ctx.owned.trails.put(this, last = new double[4]);
            last[0] = p.cx;
            last[1] = p.cy;
            last[2] = p.cz;
            last[3] = ctx.now;
            return from;
        }

        @Override
        public boolean run(EffectContext ctx)
        {
            World world = world(ctx);
            BlockShape.Placed base = PLACED.get();
            if (world == null || !shape.place(ctx, base)) return true;
            Carve.Work w = Carve.main(world);
            float hit = damage != null ? damage.eval(ctx) : 0f;
            Bounds b = new Bounds(base.cx, base.cy, base.cz, within != null ? sq(within.eval(ctx)) : Double.MAX_VALUE,
                depth != null ? (int) Math.floor(base.cy) - Math.max(0, Math.round(depth.eval(ctx))) : Integer.MIN_VALUE);
            // Everything the figure swept, for anything occupying it that is not a world block (see CarveTaps).
            LongOpenHashSet swept = CarveTaps.active() ? new LongOpenHashSet() : null;
            if (count == null) gather(w, base, hit > 0f, b, previous(ctx, base), swept);
            else scatter(ctx, w, base, hit > 0f, b, swept);
            Carve.breakAll(w, Math.max(0, Math.round(budget.eval(ctx))), hit, settings, fluids, reflow, debris);
            if (swept != null) CarveTaps.fire(world, swept);
            return true;
        }

        private static double sq(float v) {
            return (double) v * v;
        }

        /** Where a carve may reach, measured from the op's own anchor (not each scattered cut). */
        record Bounds(double x, double y, double z, double within2, int minY)
        {
            boolean allows(int bx, int by, int bz)
            {
                if (by < minY) return false;
                double dx = bx + 0.5 - x, dy = by + 0.5 - y, dz = bz + 0.5 - z;
                return dx * dx + dy * dy + dz * dz <= within2;
            }
        }

        /**
         * @param from  the anchor of the previous run to sweep from (Trail), or null for the figure alone
         * @param swept collects every position in reach before the world-block filter, or null
         */
        private void gather(Carve.Work w, BlockShape.Placed p, boolean graded, Bounds b, @Nullable double[] from,
                            @Nullable LongOpenHashSet swept)
        {
            double reach = p.reach();
            BlockShape.Visitor visit = (x, y, z) ->
            {
                if (!b.allows(x, y, z)) return;
                if (swept != null && Blocks.packable(y)) swept.add(Blocks.pack(x, y, z));
                if (w.contains(x, y, z) || !w.carvable(x, y, z, fluids, protect)) return;
                double d2 = p.distance2(x, y, z);
                w.add(x, y, z, d2, graded ? BlockDamage.scale(Math.sqrt(d2), reach, falloff) : 1f);
            };
            if (from != null) p.forEachAlong(from[0], from[1], from[2], visit);
            else p.forEach(visit);
        }

        /** Count cuts at random points in a ball (no deeper than Below under its centre), random headings and rolls. */
        private void scatter(EffectContext ctx, Carve.Work w, BlockShape.Placed base, boolean graded, Bounds b,
                             @Nullable LongOpenHashSet swept)
        {
            int n = Math.max(0, Math.round(count.eval(ctx)));
            float r = Math.max(0f, spread.eval(ctx));
            float down = below != null ? Math.max(0f, below.eval(ctx)) : r;
            BlockShape.Placed cut = CUT.get();
            for (int i = 0; i < n; i++)
            {
                double px = 0, py = 0, pz = 0;
                for (int tries = 0; tries < 8; tries++)
                {
                    px = (ctx.random() * 2 - 1) * r;
                    py = (ctx.random() * 2 - 1) * r;
                    pz = (ctx.random() * 2 - 1) * r;
                    if (px * px + py * py + pz * pz <= (double) r * r && py >= -down) break;
                }
                double yaw = ctx.random() * Math.PI * 2, pitch = Math.asin(ctx.random() * 2 - 1);
                double hx = Math.cos(pitch) * Math.cos(yaw), hy = Math.sin(pitch), hz = Math.cos(pitch) * Math.sin(yaw);
                cut.frame(base.cx + px, base.cy + py, base.cz + pz, hx, hy, hz, false, ctx.random() * 360f);
                cut.figureLike(base);
                gather(w, cut, graded, b, null, swept);
            }
        }
    }

    // ======================== PlaceBlocks ========================
    /**
     * Places a block through a {@link BlockShape}.
     *
     * <pre>
     * { "PlaceBlocks": { "Shape": { "Box": { "Width": 5, "Height": 3, "Length": 1 }, "Forward": 3 }, "Block": "Rock_Ice" } }
     * { "PlaceBlocks": { "Shape": { "Sphere": 2 }, "Block": "Rock_Magma_Cooled", "Replace": "Solid", "Restore": 8 } }
     * </pre>
     * {@code Replace}: Air (default; air and grass-like clutter), Solid (only real blocks, a reskin) or
     * All. {@code Restore}: "End" (when the owned entity running this ends) or seconds; absent is
     * permanent. {@code Collapse}: seconds a restore is spread over. {@code Quiet} (default false).
     */
    public static final class PlaceSpec implements OpSpec
    {
        public static final BuilderCodec<PlaceSpec> CODEC = BuilderCodec.builder(PlaceSpec.class, PlaceSpec::new)
            .append(new KeyedCodec<>("Shape", BlockShape.Spec.CODEC), (s, v) -> s.shape = v, s -> s.shape).add()
            .append(new KeyedCodec<>("Block", Codec.STRING), (s, v) -> s.block = v, s -> s.block).add()
            .append(new KeyedCodec<>("Replace", Codec.STRING), (s, v) -> s.replace = v, s -> s.replace).add()
            .append(new KeyedCodec<>("Budget", Formula.CODEC), (s, v) -> s.budget = v, s -> s.budget).add()
            .append(new KeyedCodec<>("Quiet", Codec.BOOLEAN), (s, v) -> s.quiet = v, s -> s.quiet).add()
            .append(new KeyedCodec<>("Restore", RawBsonArrayCodec.INSTANCE), (s, v) -> s.restore = v, s -> s.restore).add()
            .append(new KeyedCodec<>("Collapse", Formula.CODEC), (s, v) -> s.collapse = v, s -> s.collapse).add()
            .build();

        BlockShape.Spec shape;
        String block, replace;
        Formula budget, collapse;
        boolean quiet;
        BsonValue restore;

        @Override
        public Op link(Linker l)
        {
            if (shape == null || block == null)
            {
                l.error("PlaceBlocks needs a Shape and a Block");
                return ctx -> true;
            }
            BlockShape s = shape.link(l);
            if (s == null) return ctx -> true;
            return new PlaceOp(s, block(l, block, "Block"), replace(l, replace), l.expr(budget, Expr.ZERO), Carve.settings(quiet, false),
                restore(l, restore), l.expr(collapse, Expr.of(0.5f)));
        }
    }

    record PlaceOp(BlockShape shape, BlockRef block, int replace, Expr budget, int settings, @Nullable Restore restore, Expr collapse) implements Op
    {
        @Override
        public boolean run(EffectContext ctx)
        {
            World world = world(ctx);
            BlockShape.Placed p = PLACED.get();
            int id = block.id();
            if (world == null || id == Integer.MIN_VALUE || !shape.place(ctx, p)) return true;
            Carve.Work w = Carve.main(world);
            p.forEach((x, y, z) ->
            {
                if (Carve.placeable(w, x, y, z, replace, id)) w.add(x, y, z, p.distance2(x, y, z), 1f);
            });
            if (w.count() == 0) return true;
            BlockJobs.Job job = restore != null ? job(ctx, world, restore, settings, 10f) : null;
            int placed = Carve.placeAll(w, Math.max(0, Math.round(budget.eval(ctx))), id, settings, job != null ? job.ledger() : null);
            if (job != null) job.restorePace(perTick(placed, collapse.eval(ctx), ctx.tps));
            return true;
        }
    }

    // ======================== Crater ========================
    /**
     * A bowl dug into the ground under the anchor, no blast: {@code { "Crater": { "Radius": 6, "Depth": 3 } }}.
     * Keys as an Explosion's {@code Crater} block ({@link Ground.CraterSpec}), plus {@code At}, {@code Up},
     * {@code Shelter}, {@code Budget}, {@code Quiet} (default true), {@code Drops}.
     */
    public static final class CraterOpSpec implements OpSpec
    {
        public static final BuilderCodec<CraterOpSpec> CODEC = BuilderCodec.builder(CraterOpSpec.class, CraterOpSpec::new)
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Depth", Formula.CODEC), (s, v) -> s.depth = v, s -> s.depth).add()
            .append(new KeyedCodec<>("RimSharpness", Formula.CODEC), (s, v) -> s.sharpness = v, s -> s.sharpness).add()
            .append(new KeyedCodec<>("RimWall", Formula.CODEC), (s, v) -> s.wall = v, s -> s.wall).add()
            .append(new KeyedCodec<>("Platform", Formula.CODEC), (s, v) -> s.platform = v, s -> s.platform).add()
            .append(new KeyedCodec<>("PlatformSkirt", Formula.CODEC), (s, v) -> s.skirt = v, s -> s.skirt).add()
            .append(new KeyedCodec<>("PlatformSteps", Formula.CODEC), (s, v) -> s.steps = v, s -> s.steps).add()
            .append(new KeyedCodec<>("Floor", Codec.STRING), (s, v) -> s.floor = v, s -> s.floor).add()
            .append(new KeyedCodec<>("FloorSearch", Codec.INTEGER), (s, v) -> s.search = v, s -> s.search).add()
            .append(new KeyedCodec<>("FloorOffset", Codec.INTEGER), (s, v) -> s.offset = v, s -> s.offset).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("Up", Formula.CODEC), (s, v) -> s.up = v, s -> s.up).add()
            .append(new KeyedCodec<>("Shelter", Ground.ShelterSpec.CODEC), (s, v) -> s.shelter = v, s -> s.shelter).add()
            .append(new KeyedCodec<>("Budget", Formula.CODEC), (s, v) -> s.budget = v, s -> s.budget).add()
            .append(new KeyedCodec<>("Quiet", Codec.BOOLEAN), (s, v) -> s.quiet = v, s -> s.quiet).add()
            .append(new KeyedCodec<>("Drops", Codec.BOOLEAN), (s, v) -> s.drops = v, s -> s.drops).add()
            .build();

        Formula radius, depth, sharpness, wall, platform, skirt, steps, up, budget;
        String floor, at;
        Integer search, offset;
        Ground.ShelterSpec shelter;
        boolean quiet = true, drops;

        @Override
        public Op link(Linker l)
        {
            if (radius == null) l.error("a Crater needs Radius");
            Ground.CraterSpec c = new Ground.CraterSpec();
            c.depth = depth;
            c.radius = radius;
            c.sharpness = sharpness;
            c.wall = wall;
            c.platform = platform;
            c.skirt = skirt;
            c.steps = steps;
            c.floor = floor;
            if (search != null) c.search = search;
            if (offset != null) c.offset = offset;
            return new CraterOp(c.link(l), BlockShape.sphere(l.expr(radius, Expr.ONE), BlockShape.subject(l, at), Expr.ZERO, l.expr(up, Expr.ZERO)),
                shelter != null ? shelter.link(l) : null, l.expr(budget, Expr.ZERO), Carve.settings(quiet, drops));
        }
    }

    record CraterOp(Ground.Crater crater, BlockShape anchor, @Nullable Ground.Shelter shelter, Expr budget, int settings) implements Op
    {
        @Override
        public boolean run(EffectContext ctx)
        {
            World world = world(ctx);
            BlockShape.Placed p = PLACED.get();
            if (world == null || !anchor.place(ctx, p)) return true;
            CraterShape.Profile profile = crater.profile(ctx, p.reach());
            if (!profile.digs()) return true;
            Ground.Spared spared = shelter != null ? shelter.place(ctx) : null;
            Carve.Work w = Carve.main(world);
            bowl(w, null, p, profile, crater.floorY(world, p.cx, p.cy, p.cz), spared, Integer.MIN_VALUE);
            Carve.breakAll(w, Math.max(0, Math.round(budget.eval(ctx))), 0f, settings, true, true, -1);
            return true;
        }
    }

    /**
     * Gathers the bowl below {@code floorY}: each column loses {@code depthAt(d2)} blocks. {@code topY}
     * bounds it from above (an explosion's sphere owns the space above its floor plane). Beside a shelter
     * the depth eases in over its {@code Taper}; its pocket and stalk are skipped and its margin goes to
     * {@code cracked} (left standing when there is none), as gen-4's flatten did.
     */
    static void bowl(Carve.Work w, @Nullable Carve.Work cracked, BlockShape.Placed p, CraterShape.Profile profile, int floorY,
                     @Nullable Ground.Spared spared, int topY)
    {
        int r = (int) Math.ceil(profile.radius());
        int bottomY = floorY - profile.maxDepth();
        int bx = (int) Math.floor(p.cx), bz = (int) Math.floor(p.cz);
        for (int x = bx - r; x <= bx + r; x++)
        {
            for (int z = bz - r; z <= bz + r; z++)
            {
                double dx = x + 0.5 - p.cx, dz = z + 0.5 - p.cz, d2 = dx * dx + dz * dz;
                int depth = profile.depthAt(d2);
                double wardD2 = spared != null ? spared.columnD2(x, z) : Double.MAX_VALUE;
                if (spared != null && depth > 0) depth = (int) Math.round(depth * spared.depthScale(wardD2));
                boolean warded = spared != null && spared.touches(wardD2);
                for (int y = floorY; y > floorY - depth; y--)
                {
                    if (y > topY && topY != Integer.MIN_VALUE) continue;
                    double far2 = d2 + (floorY - y) * (floorY - y);
                    if (warded)
                    {
                        int zone = spared.zone(x, y, z, bottomY);
                        if (zone == Ground.INSIDE) continue;
                        if (zone == Ground.MARGIN)
                        {
                            if (cracked != null && cracked.carvable(x, y, z, false, false)) cracked.add(x, y, z, far2, 1f);
                            continue;
                        }
                    }
                    if (w.carvable(x, y, z, true, false)) w.add(x, y, z, far2, 1f);
                }
            }
        }
    }

    // ======================== Explosion ========================
    /**
     * A blast at the anchor: damage and shove with linear falloff to the rim, optionally taking terrain.
     * Its victims become the block's targets, so the ops after it apply to whoever it hit.
     *
     * <pre>
     * { "Explosion": { "Radius": 5, "Damage": 30, "Knockback": 14, "Lift": 4 } }
     * { "Explosion": { "Radius": 8, "Damage": 40, "DestroyBlocks": true, "Crumble": 3, "BlockDamage": 0.6 } }
     * { "Explosion": { "Radius": 12, "DestroyBlocks": true, "Crater": { "Depth": 6 }, "Shelter": { "Radius": 1.5 } } },
     * { "Effect": { "Id": "Burn", "Seconds": 4 } }
     * </pre>
     * {@code Filter} (default {@code Hostile}) picks who is hit; {@code Falloff} (default true) grades
     * damage and shove by distance. Terrain: {@code DestroyBlocks} removes the ball; {@code BlockDamage}
     * alone cracks it ({@code BlockFalloff} exponent); {@code Crumble} adds a cracked ring that many blocks
     * past the hole; {@code Crater} replaces the ball below its floor plane with a bowl; {@code Shape}
     * ({@link Ground.BlastSpec}, exclusive with Crater) replaces the ball with gen-4's floor-less roughened
     * solid; {@code Shelter} spares ground around the owner. {@code Budget} caps blocks per blast (0 = all).
     * {@code NpcScale} multiplies the horizontal shove on NPCs (an unconfigured Add reaches them pre-scaled
     * to about a twenty-third; 23 gives it back). {@code Types}/{@code Channel} make each hit typed, as on
     * {@code Damage}.
     */
    public static final class ExplosionSpec implements OpSpec
    {
        public static final BuilderCodec<ExplosionSpec> CODEC = BuilderCodec.builder(ExplosionSpec.class, ExplosionSpec::new)
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Damage", Formula.CODEC), (s, v) -> s.damage = v, s -> s.damage).add()
            .append(new KeyedCodec<>("Cause", Codec.STRING), (s, v) -> s.cause = v, s -> s.cause).add()
            .append(new KeyedCodec<>("Knockback", Formula.CODEC), (s, v) -> s.knockback = v, s -> s.knockback).add()
            .append(new KeyedCodec<>("Lift", Formula.CODEC), (s, v) -> s.lift = v, s -> s.lift).add()
            .append(new KeyedCodec<>("Filter", Formula.CODEC), (s, v) -> s.filter = v, s -> s.filter).add()
            .append(new KeyedCodec<>("Falloff", Codec.BOOLEAN), (s, v) -> s.falloff = v, s -> s.falloff).add()
            .append(new KeyedCodec<>("Limit", Formula.CODEC), (s, v) -> s.limit = v, s -> s.limit).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("Up", Formula.CODEC), (s, v) -> s.up = v, s -> s.up).add()
            .append(new KeyedCodec<>("DestroyBlocks", Codec.BOOLEAN), (s, v) -> s.destroy = v, s -> s.destroy).add()
            .append(new KeyedCodec<>("BlockDamage", Formula.CODEC), (s, v) -> s.blockDamage = v, s -> s.blockDamage).add()
            .append(new KeyedCodec<>("BlockFalloff", Codec.FLOAT), (s, v) -> s.blockFalloff = v, s -> s.blockFalloff).add()
            .append(new KeyedCodec<>("Crumble", Formula.CODEC), (s, v) -> s.crumble = v, s -> s.crumble).add()
            .append(new KeyedCodec<>("Crater", Ground.CraterSpec.CODEC), (s, v) -> s.crater = v, s -> s.crater).add()
            .append(new KeyedCodec<>("Shelter", Ground.ShelterSpec.CODEC), (s, v) -> s.shelter = v, s -> s.shelter).add()
            .append(new KeyedCodec<>("Budget", Formula.CODEC), (s, v) -> s.budget = v, s -> s.budget).add()
            .append(new KeyedCodec<>("Quiet", Codec.BOOLEAN), (s, v) -> s.quiet = v, s -> s.quiet).add()
            .append(new KeyedCodec<>("Shape", Ground.BlastSpec.CODEC), (s, v) -> s.shape = v, s -> s.shape).add()
            .append(new KeyedCodec<>("NpcScale", Formula.CODEC), (s, v) -> s.npcScale = v, s -> s.npcScale).add()
            .append(new KeyedCodec<>("Protect", Codec.STRING), (s, v) -> s.protect = v, s -> s.protect).add()
            .append(new KeyedCodec<>("Types", RawBsonArrayCodec.INSTANCE), (s, v) -> s.types = v, s -> s.types).add()
            .append(new KeyedCodec<>("Channel", Codec.STRING), (s, v) -> s.channel = v, s -> s.channel).add()
            .build();

        Formula radius, damage, knockback, lift, filter, limit, up, blockDamage, crumble, budget, npcScale;
        String cause, at, protect, channel;
        boolean falloff = true, destroy, quiet = true;
        float blockFalloff = BlockDamage.FLAT;
        Ground.CraterSpec crater;
        Ground.ShelterSpec shelter;
        Ground.BlastSpec shape;
        BsonValue types;

        @Override
        public Op link(Linker l)
        {
            if (radius == null) l.error("an Explosion needs Radius");
            boolean terrain = destroy || blockDamage != null;
            if ((crater != null || shelter != null || crumble != null || shape != null) && !terrain)
                l.error("Crater, Shape, Crumble and Shelter need DestroyBlocks or BlockDamage");
            if (shape != null && crater != null)
                l.error("Shape and Crater are two answers to one question: Shape is a solid measured from the centre, Crater a bowl measured from the ground; write one");
            if (protect != null && !"Containers".equals(protect) && !"None".equals(protect)) l.error("Protect is None or Containers");
            Expr r = l.expr(radius, Expr.ONE);
            return new ExplosionOp(BlockShape.sphere(r, BlockShape.subject(l, at), Expr.ZERO, l.expr(up, Expr.ZERO)), r,
                l.optionalExpr(damage), l.causeIndex(cause), l.optionalExpr(knockback), l.expr(lift, Expr.ZERO),
                filter != null ? l.expr(filter, Expr.ONE) : l.expr("Hostile", Expr.ONE), l.optionalExpr(limit), falloff,
                destroy, l.optionalExpr(blockDamage), blockFalloff, l.optionalExpr(crumble),
                crater != null ? crater.link(l) : null, shelter != null ? shelter.link(l) : null, l.expr(budget, Expr.ZERO),
                Carve.settings(quiet, false), shape != null ? shape.link(l) : null, l.optionalExpr(npcScale), "Containers".equals(protect),
                TypedDamage.compile(l, types, channel));
        }
    }

    record ExplosionOp(BlockShape anchor, Expr radius, @Nullable Expr damage, int cause, @Nullable Expr knockback, Expr lift, Expr filter,
                       @Nullable Expr limit, boolean falloff, boolean destroy, @Nullable Expr blockDamage, float blockFalloff,
                       @Nullable Expr crumble, @Nullable Ground.Crater crater, @Nullable Ground.Shelter shelter, Expr budget,
                       int settings, @Nullable Ground.Blast shape, @Nullable Expr npcScale, boolean protect,
                       @Nullable DamageComposition types) implements Op
    {
        @Override
        public boolean run(EffectContext ctx)
        {
            BlockShape.Placed p = PLACED.get();
            if (!anchor.place(ctx, p)) return true;
            double r = p.reach();
            entities(ctx, p, r);
            if (destroy || blockDamage != null) terrain(ctx, p, r);
            return true;
        }

        private void entities(EffectContext ctx, BlockShape.Placed p, double r)
        {
            ctx.clearTargets();
            if (r <= 0) return;
            Vector3d c = new Vector3d(p.cx, p.cy, p.cz);
            List<Ref<EntityStore>> found = SpatialResource.getThreadLocalReferenceList();
            ctx.store.getResource(CollisionModule.get().getTangibleEntitySpatialResourceType()).getSpatialStructure().collect(c, r, found);
            Vector3d at = AT.get();
            for (int i = 0; i < found.size(); i++)
            {
                Ref<EntityStore> ref = found.get(i);
                if (ref != null && ref.isValid() && ctx.position(ref, at) && at.distanceSquared(c) <= r * r) ctx.addTarget(ref);
            }
            ctx.filterTargets(filter);
            if (limit != null) ctx.limitTargets((int) limit.eval(ctx));
            int n = ctx.targetCount();
            for (int i = 0; i < n; i++)
            {
                Ref<EntityStore> t = ctx.targetAt(i);
                if (!ctx.position(t, at)) continue;
                ctx.target = t;
                double dx = at.x - c.x, dy = at.y - c.y, dz = at.z - c.z;
                double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                float scale = falloff ? (float) Math.max(0.0, 1.0 - d / r) : 1f;
                if (damage != null)
                {
                    float amount = damage.eval(ctx) * scale;
                    if (amount > 0f)
                    {
                        if (types != null) TypedDamage.queue(ctx, t, cause, amount, types);
                        else ctx.sinks().damage(t, ctx.caster, amount, cause, ctx.abilityIndex);
                    }
                }
                // A channel with no Damage is the striker's own strength on it, unscaled by distance.
                else if (types != null) TypedDamage.queue(ctx, t, cause, 0f, types);
                if (knockback != null && !OwnedRoster.same(t, ctx.self))
                {
                    double h = Math.sqrt(dx * dx + dz * dz);
                    float k = knockback.eval(ctx) * scale;
                    float kx = h > 1e-3 ? (float) (dx / h * k) : 0f, kz = h > 1e-3 ? (float) (dz / h * k) : 0f;
                    // An unconfigured Add reaches an NPC pre-scaled to about a twenty-third of its horizontal; NpcScale gives it back.
                    if (npcScale != null && ctx.access.getComponent(t, NPCComponent.getComponentType()) != null)
                    {
                        float npc = npcScale.eval(ctx);
                        kx *= npc;
                        kz *= npc;
                    }
                    ctx.sinks().velocity(t, kx, lift.eval(ctx) * scale, kz, false);
                }
            }
            ctx.target = null;
        }

        private void terrain(EffectContext ctx, BlockShape.Placed p, double r)
        {
            World world = world(ctx);
            if (world == null) return;
            Ground.Spared spared = shelter != null ? shelter.place(ctx) : null;
            float ring = crumble != null ? Math.max(0f, crumble.eval(ctx)) : 0f;
            float hit = blockDamage != null ? blockDamage.eval(ctx) : 0f;
            int cap = Math.max(0, Math.round(budget.eval(ctx)));
            if (shape != null)
            {
                solid(ctx, world, p, r, ring, hit, spared, cap);
                return;
            }
            CraterShape.Profile profile = crater != null ? crater.profile(ctx, r) : null;
            int floorY = profile != null ? crater.floorY(world, p.cx, p.cy, p.cz) : Integer.MIN_VALUE;

            Carve.Work hole = Carve.main(world);
            Carve.Work cracked = Carve.ring(world);
            double outer = r + ring, r2 = r * r, outer2 = outer * outer;
            int lo = (int) Math.floor(-outer), hi = (int) Math.ceil(outer);
            int bx = (int) Math.floor(p.cx), by = (int) Math.floor(p.cy), bz = (int) Math.floor(p.cz);
            int bottomY = by + lo;
            for (int x = bx + lo; x <= bx + hi; x++)
            {
                for (int z = bz + lo; z <= bz + hi; z++)
                {
                    boolean warded = spared != null && spared.touches(spared.columnD2(x, z));
                    for (int y = by + lo; y <= by + hi; y++)
                    {
                        // Below the floor plane the bowl alone decides (gathered after this loop).
                        if (profile != null && y <= floorY) continue;
                        double d2 = p.distance2(x, y, z);
                        if (d2 > outer2) continue;
                        boolean inHole = d2 <= r2;
                        if (warded)
                        {
                            // Inside the pocket nothing is touched; in its margin the hole becomes ring.
                            int zone = spared.zone(x, y, z, bottomY);
                            if (zone == Ground.INSIDE) continue;
                            if (zone == Ground.MARGIN && inHole)
                            {
                                if (hole.carvable(x, y, z, false, protect)) cracked.add(x, y, z, d2, BlockDamage.scale(Math.sqrt(d2), r, blockFalloff));
                                continue;
                            }
                        }
                        if (!hole.carvable(x, y, z, destroy, protect)) continue;
                        if (inHole)
                        {
                            if (destroy) hole.add(x, y, z, d2, 1f);
                            else cracked.add(x, y, z, d2, BlockDamage.scale(Math.sqrt(d2), r, blockFalloff));
                        }
                        else if (ring > 0f) cracked.add(x, y, z, d2, (float) (1.0 - (Math.sqrt(d2) - r) / ring));
                    }
                }
            }
            if (profile != null && profile.digs()) bowl(destroy ? hole : cracked, cracked, p, profile, floorY, spared, Integer.MIN_VALUE);
            if (hole.count() > 0) Carve.breakAll(hole, cap, 0f, settings, true, true, -1);
            if (cracked.count() > 0) Carve.breakAll(cracked, cap, hit > 0f ? hit : 0.5f, settings, false, false, -1);
        }

        /**
         * gen-4's {@code Explosion.carve}: every block judged by its own normalised distance from the lifted
         * centre against a noise-roughened surface, no floor plane. The shatter ring is the same solid grown
         * by {@code crumble} along the radius (only with DestroyBlocks), graded by {@code BlockDamage} and
         * written only when that is set; clutter in the ring joins the hole. Without DestroyBlocks the hole
         * is graded too. Falloffs reach the furthest the solid can wobble, from the real centre. Beside a
         * shelter the floor rises to the sheltered feet over its Taper, so the pocket stands as a pillar.
         */
        private void solid(EffectContext ctx, World world, BlockShape.Placed p, double range, float crumble, float hit,
                           @Nullable Ground.Spared ward, int cap)
        {
            Ground.Solid s = shape.solve(ctx, range);
            double ring = destroy && crumble > 0f ? 1.0 + crumble / s.radius : 1.0;
            double outermost = s.widest() * ring, inside = s.narrowest();
            double cx = p.cx, cy = p.cy + s.lift, cz = p.cz;
            int span = (int) Math.ceil(s.radius * outermost);
            int baseX = (int) Math.floor(cx), baseZ = (int) Math.floor(cz);
            int topY = Math.min((int) Math.floor(cy + s.height * outermost), Blocks.MAX_PACKED_Y);
            int bottomY = Math.max((int) Math.floor(cy - s.depth * outermost), Blocks.MIN_PACKED_Y);
            double far = Math.max(s.radius, Math.max(s.height, s.depth)) + Math.abs(s.lift);
            double holeFall = far * s.widest(), ringFall = far * outermost;

            Carve.Work hole = Carve.main(world);
            Carve.Work cracked = Carve.ring(world);
            for (int dx = -span; dx <= span; dx++)
            {
                int x = baseX + dx;
                double ex = x + 0.5 - cx;
                for (int dz = -span; dz <= span; dz++)
                {
                    int z = baseZ + dz;
                    double across = s.across(ex, z + 0.5 - cz);
                    if (across > outermost * outermost) continue;
                    double wardD2 = ward == null ? Double.MAX_VALUE : ward.columnD2(x, z);
                    boolean warded = ward != null && ward.touches(wardD2);
                    int lowest = bottomY;
                    if (ward != null)
                    {
                        // The slope runs down to this column's own hole floor, not the padded walk bottom.
                        double floor = cy - s.depth * Math.sqrt(Math.max(0.0, 1.0 - across));
                        double held = ward.floorAt(x, z, wardD2, floor);
                        if (held > floor) lowest = Math.max(bottomY, (int) Math.ceil(held));
                    }
                    for (int y = lowest; y <= topY; y++)
                    {
                        double reach = s.reach(across, y + 0.5 - cy);
                        if (reach > outermost) continue;
                        // Noise only where it can change the answer.
                        double surface = reach < inside ? 1.0 : s.surface(x, y, z);
                        boolean inCrater = reach <= surface;
                        if (!inCrater && reach > surface * ring) continue;
                        if (warded)
                        {
                            int zone = ward.zone(x, y, z, bottomY);
                            if (zone == Ground.INSIDE) continue;
                            if (zone == Ground.MARGIN) inCrater = false;
                        }
                        double d2 = p.distance2(x, y, z);
                        int id = inCrater ? 0 : hole.idAt(x, y, z);
                        if (inCrater || id != Integer.MIN_VALUE && Blocks.clutter(id))
                        {
                            if (destroy)
                            {
                                if (hole.carvable(x, y, z, true, protect)) hole.add(x, y, z, d2, 1f);
                            }
                            else if (hole.carvable(x, y, z, false, protect)) cracked.add(x, y, z, d2, BlockDamage.scale(Math.sqrt(d2), holeFall, blockFalloff));
                        }
                        else if (blockDamage != null && hole.carvable(x, y, z, false, protect))
                        {
                            cracked.add(x, y, z, d2, BlockDamage.scale(Math.sqrt(d2), ringFall, blockFalloff));
                        }
                    }
                }
            }
            if (hole.count() > 0) Carve.breakAll(hole, cap, 0f, settings, true, true, -1);
            if (cracked.count() > 0 && hit > 0f) Carve.breakAll(cracked, cap, hit, settings, false, false, -1);
        }
    }

    // ======================== Dome ========================
    /**
     * A domain's building: a shell sphere (the whole sphere, so it meets ground that falls away below the
     * floor) around a floor disc, the interior above the floor cleared, built a slice per tick and given back
     * when the owned entity running it ends. Same walk as gen-4's structures: a planar wavefront along the
     * caster's look snapped to eight directions ({@code Sweep: "Up"} rises instead), shell and floor first,
     * the inside cleared after; the collapse runs the wavefront back ({@code ClearSweep}: Reverse, the
     * default, starts at the far side; Match retraces the build).
     *
     * <pre>
     * { "Dome": { "Radius": "Radius", "Shell": "Domain_Wool_Black", "Floor": "Domain_Stone_Aqua" } }
     * { "Dome": { "Radius": 30, "Open": true, "Clear": false, "Floor": "Domain_Stone_Cobble", "Forward": -6 } }
     * </pre>
     * {@code Thickness} (1) of shell; {@code FloorDepth} (1); {@code Clear} (default true) empties the
     * inside; {@code Open} leaves out the shell (an open domain); {@code Seconds} (1) to build,
     * {@code Collapse} (1) to give back; {@code Restore} "End" (default) or seconds; {@code Claim}
     * (default true) keeps ability carves (its own cuts included) off it while it stands.
     */
    public static final class DomeSpec implements OpSpec
    {
        public static final BuilderCodec<DomeSpec> CODEC = BuilderCodec.builder(DomeSpec.class, DomeSpec::new)
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Thickness", Formula.CODEC), (s, v) -> s.thickness = v, s -> s.thickness).add()
            .append(new KeyedCodec<>("Shell", Codec.STRING), (s, v) -> s.shell = v, s -> s.shell).add()
            .append(new KeyedCodec<>("Floor", Codec.STRING), (s, v) -> s.floor = v, s -> s.floor).add()
            .append(new KeyedCodec<>("FloorDepth", Codec.INTEGER), (s, v) -> s.floorDepth = v, s -> s.floorDepth).add()
            .append(new KeyedCodec<>("Clear", Codec.BOOLEAN), (s, v) -> s.clear = v, s -> s.clear).add()
            .append(new KeyedCodec<>("Open", Codec.BOOLEAN), (s, v) -> s.open = v, s -> s.open).add()
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Collapse", Formula.CODEC), (s, v) -> s.collapse = v, s -> s.collapse).add()
            .append(new KeyedCodec<>("Restore", RawBsonArrayCodec.INSTANCE), (s, v) -> s.restore = v, s -> s.restore).add()
            .append(new KeyedCodec<>("Claim", Codec.BOOLEAN), (s, v) -> s.claim = v, s -> s.claim).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("Forward", Formula.CODEC), (s, v) -> s.forward = v, s -> s.forward).add()
            .append(new KeyedCodec<>("Sweep", Codec.STRING), (s, v) -> s.sweep = v, s -> s.sweep).add()
            .append(new KeyedCodec<>("ClearSweep", Codec.STRING), (s, v) -> s.clearSweep = v, s -> s.clearSweep).add()
            .build();

        Formula radius, thickness, seconds, collapse, forward;
        String shell, floor, at, sweep, clearSweep;
        int floorDepth = 1;
        boolean clear = true, open, claim = true;
        BsonValue restore;

        @Override
        public Op link(Linker l)
        {
            if (radius == null) l.error("a Dome needs Radius");
            if (shell == null && !open) l.error("a Dome needs a Shell block (or Open: true)");
            if (sweep != null && !"Aim".equals(sweep) && !"Up".equals(sweep)) l.error("Sweep is Aim or Up");
            if (clearSweep != null && !"Reverse".equals(clearSweep) && !"Match".equals(clearSweep)) l.error("ClearSweep is Reverse or Match");
            Restore r = restore != null ? restore(l, restore) : new Restore(true, null);
            BlockShape s = BlockShape.sphere(l.expr(radius, Expr.ONE), BlockShape.subject(l, at), l.expr(forward, Expr.ZERO), Expr.ZERO);
            return new DomeOp(s, open ? null : block(l, shell, "Shell"), block(l, floor, "Floor"), Math.max(0, floorDepth),
                l.expr(thickness, Expr.ONE), clear, l.expr(seconds, Expr.ONE), l.expr(collapse, Expr.ONE),
                r != null ? r : new Restore(true, null), claim, "Up".equals(sweep), "Match".equals(clearSweep));
        }
    }

    record DomeOp(@Nullable BlockShape anchor, @Nullable BlockRef shell, @Nullable BlockRef floor, int floorDepth, Expr thickness,
                  boolean clear, Expr seconds, Expr collapse, Restore restore, boolean claim, boolean sweepUp,
                  boolean matchCollapse) implements Op
    {
        @Override
        public boolean run(EffectContext ctx)
        {
            World world = world(ctx);
            BlockShape.Placed p = PLACED.get();
            if (world == null || anchor == null || !anchor.place(ctx, p)) return true;
            double r = p.reach(), t = Math.max(1.0, thickness.eval(ctx));
            int shellId = shell != null ? shell.id() : Integer.MIN_VALUE;
            int floorId = floor != null ? floor.id() : Integer.MIN_VALUE;
            int floorY = (int) Math.floor(p.cy) - 1;
            int bx = (int) Math.floor(p.cx), bz = (int) Math.floor(p.cz), ir = (int) Math.ceil(r);

            // gen-4's structure walk: a planar wavefront along the caster's look snapped to eight
            // directions (or straight up/down), shell and floor first, the interior cleared after.
            Vector3d look = AT.get();
            if (!ctx.facing(ctx.caster, look) && !ctx.heading(look)) look.set(0, 0, -1);
            byte sweep = sweepUp ? Orientation.PLUS_Y : Orientation.sweepOf(look);
            byte clearSweep = matchCollapse ? sweep : Orientation.reverse(sweep);

            long[] plan = new long[256];
            int[] ids = new int[256];
            long[] keys = new long[256];
            int n = 0;
            double inner = Math.max(0, r - t), r2 = r * r, in2 = inner * inner;
            int cy = (int) Math.floor(p.cy);
            for (int y = cy - ir; y <= cy + ir; y++)
            {
                if (!Blocks.packable(y)) continue;
                for (int x = bx - ir; x <= bx + ir; x++)
                {
                    for (int z = bz - ir; z <= bz + ir; z++)
                    {
                        double d2 = p.distance2(x, y, z);
                        if (d2 > r2) continue;
                        int id, stage = 0;
                        // The shell is the whole sphere, so it meets ground that falls away below the floor.
                        if (d2 > in2 && shellId != Integer.MIN_VALUE) id = shellId;
                        else if (y <= floorY && y > floorY - floorDepth) id = floorId;
                        else if (y > floorY && clear)
                        {
                            id = BlockJobs.CLEAR;
                            stage = 1;
                        }
                        else id = Integer.MIN_VALUE;
                        if (id == Integer.MIN_VALUE) continue;
                        if (n == plan.length)
                        {
                            plan = java.util.Arrays.copyOf(plan, n * 2);
                            ids = java.util.Arrays.copyOf(ids, n * 2);
                            keys = java.util.Arrays.copyOf(keys, n * 2);
                        }
                        plan[n] = Blocks.pack(x, y, z);
                        ids[n] = id;
                        // stage | plane along the sweep | height inside the plane (each plane fills bottom-up) | entry
                        long along = Orientation.along(x - bx, y - cy, z - bz, sweep) + 1024L;
                        keys[n] = (long) stage << 62 | (along & 0x7FF) << 51 | ((long) (y - cy + 1024) & 0x7FF) << 40 | n;
                        n++;
                    }
                }
            }
            if (n == 0) return true;
            java.util.Arrays.sort(keys, 0, n);
            long[] sortedPlan = new long[n];
            int[] sortedIds = new int[n];
            for (int i = 0; i < n; i++)
            {
                int at = (int) (keys[i] & 0xFFFFFFFFFFL);
                sortedPlan[i] = plan[at];
                sortedIds[i] = ids[at];
            }
            int ox = bx, oy = cy, oz = bz;
            BlockLedger.Rank rank = (x, y, z) -> Orientation.along(x - ox, y - oy, z - oz, clearSweep);

            Ref<EntityStore> holder = restore.onEnd() && ctx.owned != null ? ctx.self : null;
            long restoreAt = Long.MAX_VALUE;
            if (holder == null)
            {
                float secs = restore.seconds() != null ? restore.seconds().eval(ctx) : 30f;
                restoreAt = ctx.now + Math.max(1L, ctx.ticks(secs));
            }
            ctx.world().blocks.build(world, holder, sortedPlan, sortedIds, n, rank, perTick(n, seconds.eval(ctx), ctx.tps),
                perTick(n, collapse.eval(ctx), ctx.tps), restoreAt, Carve.settings(true, false), claim);
            return true;
        }
    }
}
