package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.math.raycast.RaycastAABB;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability.data.world.BlockClaims;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.world.Fluids;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import org.bson.BsonValue;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nullable;

/** A block as something a hook points at and trades: the block cursor, and swapping two cells. */
public final class BlockOps
{
    private BlockOps() {}

    private static final int QUIET = SetBlockSettings.NO_DROP_ITEMS | SetBlockSettings.NO_SEND_PARTICLES | SetBlockSettings.NO_SEND_AUDIO;

    // ======================== AimBlock ========================
    /**
     * Puts the block cursor (the {@code "Block"} anchor) on the block the caster aims at.
     *
     * <pre>
     * { "AimBlock": { "Range": 12 } }
     * { "AimBlock": { "Range": 12, "Blocks": "Arcane_Loose_Blocks", "BlockRadius": 1.25 } }
     * </pre>
     *
     * <ul>
     * <li>The line runs from the eye along the look and stops at the first block's own hitbox (a grass tuft is
     *     hit where it is, not as a whole cell).</li>
     * <li>{@code Blocks}: a {@code BlockTypeList} the answer must be in. A struck block outside it is only where
     *     the crosshair landed.</li>
     * <li>{@code BlockRadius}: aim assist when the line gave no acceptable block. Where the crosshair landed on
     *     something, the listed block nearest that point within the radius; where it landed on nothing and no
     *     list is named, the first solid block the radius-fattened line enters (blocks around the eye refused).
     *     Into open sky with a list named there is no answer.</li>
     * <li>No block: the block ends ({@code "Else": "Skip"}: carries on without a cursor), and {@code Found}
     *     afterwards reads 0.</li>
     * </ul>
     */
    public static final class AimBlockSpec implements OpSpec
    {
        public static final BuilderCodec<AimBlockSpec> CODEC = BuilderCodec.builder(AimBlockSpec.class, AimBlockSpec::new)
            .append(new KeyedCodec<>("Range", Formula.CODEC), (s, v) -> s.range = v, s -> s.range).add()
            .append(new KeyedCodec<>("Blocks", Codec.STRING), (s, v) -> s.blocks = v, s -> s.blocks).add()
            .append(new KeyedCodec<>("BlockRadius", Formula.CODEC), (s, v) -> s.blockRadius = v, s -> s.blockRadius).add()
            .append(new KeyedCodec<>("Else", Codec.STRING), (s, v) -> s.otherwise = v, s -> s.otherwise).add()
            .build();

        Formula range, blockRadius;
        String blocks, otherwise;

        @Override
        public Op link(Linker l)
        {
            Expr reach = l.expr(range, Expr.of(8f));
            Expr assist = l.optionalExpr(blockRadius);
            String list = blocks != null ? l.text(blocks) : null;
            boolean skip = "Skip".equalsIgnoreCase(otherwise);
            return ctx ->
            {
                ctx.hasBlock = false;
                Vector3i cell = new Vector3i();
                if (aim(ctx, reach.eval(ctx), list, assist != null ? assist.eval(ctx) : 0f, cell))
                {
                    ctx.hasBlock = true;
                    ctx.blockX = cell.x;
                    ctx.blockY = cell.y;
                    ctx.blockZ = cell.z;
                    return true;
                }
                if (!skip) ctx.clearTargets();
                return skip;
            };
        }
    }

    private static boolean aim(EffectContext ctx, float reach, @Nullable String list, float tolerance, Vector3i out)
    {
        Vector3d eye = new Vector3d(), dir = new Vector3d();
        if (!ctx.position(ctx.caster, eye) || !ctx.facing(ctx.caster, dir)) return false;
        eye.y += Anchor.EYE;
        World world = ctx.store.getExternalData().getWorld();
        Vector3i hit = new Vector3i();
        double t = Blocks.raycast(world, eye.x, eye.y, eye.z, dir.x, dir.y, dir.z, reach, hit);
        boolean landed = !Double.isNaN(t);
        double maxT = landed ? t : reach;
        if (landed && (list == null || Blocks.inList(list, Blocks.idAt(world, hit.x, hit.y, hit.z))))
        {
            out.set(hit);
            return true;
        }
        if (tolerance <= 0f || (!landed && list != null)) return false;
        return landed ? nearPoint(world, eye, dir, maxT, tolerance, list, out) : nearLine(world, eye, dir, maxT, tolerance, out);
    }

    /** The listed block nearest where the line landed, within {@code tolerance} of it. */
    private static boolean nearPoint(World world, Vector3d origin, Vector3d dir, double landing, double tolerance, @Nullable String list, Vector3i found)
    {
        double ax = origin.x + dir.x * landing, ay = origin.y + dir.y * landing, az = origin.z + dir.z * landing;
        int cx = (int) Math.floor(ax), cy = (int) Math.floor(ay), cz = (int) Math.floor(az);
        // +1: the anchor can sit anywhere inside its cell.
        int span = (int) Math.ceil(tolerance) + 1;
        int air = Blocks.air();
        double best = Double.MAX_VALUE;
        for (int x = cx - span; x <= cx + span; x++)
        {
            for (int z = cz - span; z <= cz + span; z++)
            {
                for (int y = cy - span; y <= cy + span; y++)
                {
                    int id = Blocks.idAt(world, x, y, z);
                    if (id == Integer.MIN_VALUE || id == air || !Blocks.inList(list, id)) continue;
                    // Distance to the cell's box, so the anchor's own cell measures zero.
                    double dx = ax < x ? x - ax : Math.max(0.0, ax - (x + 1));
                    double dy = ay < y ? y - ay : Math.max(0.0, ay - (y + 1));
                    double dz = az < z ? z - az : Math.max(0.0, az - (z + 1));
                    double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d > tolerance || d >= best) continue;
                    best = d;
                    found.set(x, y, z);
                }
            }
        }
        return best != Double.MAX_VALUE;
    }

    /**
     * The first non-clutter block the tolerance-inflated line enters (a listless ray into open sky): the
     * same rule as an entity ray's width. A box containing the eye is refused.
     */
    private static boolean nearLine(World world, Vector3d origin, Vector3d dir, double reach, double tolerance, Vector3i found)
    {
        double step = 0.5;
        int span = (int) Math.ceil(tolerance + step * 0.5 + 0.5);
        int air = Blocks.air();
        double bestT = Double.NaN;
        for (double along = 0.0; along <= reach; along += step)
        {
            if (!Double.isNaN(bestT) && along - span - tolerance > bestT) break;
            int cx = (int) Math.floor(origin.x + dir.x * along), cy = (int) Math.floor(origin.y + dir.y * along), cz = (int) Math.floor(origin.z + dir.z * along);
            for (int x = cx - span; x <= cx + span; x++)
            {
                for (int z = cz - span; z <= cz + span; z++)
                {
                    for (int y = cy - span; y <= cy + span; y++)
                    {
                        int id = Blocks.idAt(world, x, y, z);
                        if (id == Integer.MIN_VALUE || id == air || Blocks.clutter(id)) continue;
                        double t = RaycastAABB.intersect(x - tolerance, y - tolerance, z - tolerance, x + 1 + tolerance, y + 1 + tolerance, z + 1 + tolerance,
                            origin.x, origin.y, origin.z, dir.x, dir.y, dir.z);
                        if (!Double.isFinite(t) || t < 0.0 || t > reach) continue;
                        if (!Double.isNaN(bestT) && t >= bestT) continue;
                        bestT = t;
                        found.set(x, y, z);
                    }
                }
            }
        }
        return !Double.isNaN(bestT);
    }

    // ======================== SwapBlock ========================
    /**
     * Exchanges the blocks at two anchors and moves nobody ({@code Teleport} does that half).
     *
     * <pre>
     * { "SwapBlock": { "At": "Block", "With": "Self", "Only": "Arcane_Loose_Blocks" } }
     * </pre>
     *
     * Air counts as a thing to exchange. {@code Only}: a {@code BlockTypeList} restricting what may travel.
     * Block entities, protected and claimed cells never move; if either end refuses, neither is written.
     * {@code Quiet} (default true): no drops, sound or particles. Both cells are read when the op runs, so
     * one line is a real exchange (two moves would see each other's writes).
     */
    public static final class SwapBlockSpec implements OpSpec
    {
        public static final BuilderCodec<SwapBlockSpec> CODEC = BuilderCodec.builder(SwapBlockSpec.class, SwapBlockSpec::new)
            .append(new KeyedCodec<>("At", RawBsonArrayCodec.INSTANCE), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("With", RawBsonArrayCodec.INSTANCE), (s, v) -> s.with = v, s -> s.with).add()
            .append(new KeyedCodec<>("Only", Codec.STRING), (s, v) -> s.only = v, s -> s.only).add()
            .append(new KeyedCodec<>("Quiet", Codec.BOOLEAN), (s, v) -> s.quiet = v, s -> s.quiet).add()
            .build();

        BsonValue at, with;
        String only;
        boolean quiet = true;

        @Override
        public Op link(Linker l)
        {
            if (at == null || with == null) l.error("an exchange needs both ends: At and With, each an anchor like \"Block\", \"Self\" or \"Target\"");
            Anchor here = Anchor.parse(l, at, Anchor.BLOCK), there = Anchor.parse(l, with, Anchor.SELF);
            String list = only != null ? l.text(only) : null;
            boolean silent = quiet;
            return ctx ->
            {
                Vector3d a = new Vector3d(), b = new Vector3d();
                if (here.resolve(ctx, a) && there.resolve(ctx, b)) swapCells(ctx, a, b, list, silent);
                return true;
            };
        }
    }

    /** Trades the blocks in the cells holding {@code a} and {@code b}. @return whether anything was written */
    static boolean swapCells(EffectContext ctx, Vector3d a, Vector3d b, @Nullable String only, boolean quiet)
    {
        World world = ctx.store.getExternalData().getWorld();
        int ax = (int) Math.floor(a.x), ay = (int) Math.floor(a.y), az = (int) Math.floor(a.z);
        int bx = (int) Math.floor(b.x), by = (int) Math.floor(b.y), bz = (int) Math.floor(b.z);
        if (ax == bx && ay == by && az == bz) return false;
        // Both reads before either write is queued.
        long from = Blocks.stateAt(world, ax, ay, az), to = Blocks.stateAt(world, bx, by, bz);
        if (from == Blocks.NOT_LOADED || to == Blocks.NOT_LOADED || from == to) return false;
        // Both ends checked before either is written, so a refusal cannot duplicate or delete a block.
        if (!movable(world, from, ax, ay, az, only) || !movable(world, to, bx, by, bz, only)) return false;
        int settings = quiet ? QUIET : SetBlockSettings.NO_DROP_ITEMS;
        write(world, bx, by, bz, from, settings);
        write(world, ax, ay, az, to, settings);
        return true;
    }

    /** Air always moves; block entities never (their contents live in the chunk store); then the list. */
    private static boolean movable(World world, long state, int x, int y, int z, @Nullable String only)
    {
        int id = Blocks.stateId(state);
        if (id == Blocks.air()) return true;
        if (Blocks.indestructible(id) || BlockClaims.claimed(world, x, y, z)) return false;
        if (!Blocks.inList(only, id)) return false;
        return !Blocks.hasBlockEntity(world, x, y, z);
    }

    /** Through {@code restoreAll} so rotation and filler survive; drains the cell (fluid is its own palette). */
    private static void write(World world, int x, int y, int z, long state, int settings)
    {
        Blocks.restoreAll(world, new long[] { Blocks.pack(x, y, z) }, new long[] { state }, null, 1, settings);
        if (Blocks.stateId(state) != Blocks.air()) Fluids.clear(world, x, y, z, false);
    }
}
