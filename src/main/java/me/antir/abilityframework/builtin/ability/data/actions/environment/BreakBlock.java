package me.antir.abilityframework.builtin.ability.data.actions.environment;

import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability.data.world.BlockColumn;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.QueryKind;
import me.antir.abilityframework.builtin.ability.data.query.QueryResult;
import me.antir.abilityframework.builtin.ability.data.world.BlockDamage;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.world.Fluids;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Removes (or damages) blocks the query found. Inside a {@code ForEach} it breaks the current block;
 * outside, it breaks the whole last sweep in one chunk-grouped pass (per-chunk rather than per-block
 * cost).
 *
 * <pre>
 * { "Query": { "Ray": { "Range": 5 } } },
 * { "ForEach": { "Take": "Blocks", "Do": [ { "BreakBlock": {} } ] } }
 *
 * { "Query": { "Volume": { "Shape": "Lattice", "Radius": 18, "Spacing": 4 } } },
 * { "BreakBlock": { "MaxPerTick": 320, "Quiet": true } }
 *
 * { "BreakBlock": { "Damage": 0.34, "Falloff": 2 } }
 * </pre>
 *
 * <ul>
 * <li>{@code "DropItems"}: default false.</li>
 * <li>{@code "Quiet"}: skips particles, audio, neighbour reconnection and heightmap updates, but
 *     still notifies clients. The engine has no batch relight.</li>
 * <li>{@code "Fluids"}: {@code Break} (default) also clears the separate fluid palette (open water
 *     reads as air in the block palette); {@code Keep} leaves it. {@code "Reflow"} (default true)
 *     wakes neighbouring fluid to close over the hole.</li>
 * <li>{@code "Damage"}: engine 0..1 block health per hit (cracks, regen); a block clears when it
 *     runs out. Absent destroys outright. Soft blocks (grass, crops) take a full hit per the engine's
 *     own mining rule, see {@code BlockDamage.cut}.</li>
 * <li>{@code "Falloff"}: {@code 1 - (d/r)^curve} from the query's origin, radius from the query's
 *     shape. No origin means flat.</li>
 * <li>{@code "MaxPerTick"}: counts blocks broken, not positions walked; when it is below the sweep
 *     size the nearest blocks to the origin go first. Under {@code Damage} the budget keeps hitting
 *     the same nearest subset until it dies, so the carve eats outward.</li>
 * <li>{@code "Protect": "Containers"} steps around block entities (default: break them).</li>
 * </ul>
 */
public final class BreakBlock implements IAction
{
    /** Notify and state updates stay on, or clients keep rendering removed blocks. */
    private static final int QUIET = SetBlockSettings.NO_SEND_PARTICLES
        | SetBlockSettings.NO_SEND_AUDIO
        | SetBlockSettings.NO_UPDATE_NEIGHBOR_CONNECTIONS
        | SetBlockSettings.NO_UPDATE_HEIGHTMAP;

    /** Distance bands per block for {@link #nearest}; the band thickness is the carve edge's raggedness. */
    private static final int BANDS_PER_BLOCK = 4;

    /** Reaches 128 blocks; anything further lands in the last band. */
    private static final int MAX_BANDS = 128 * BANDS_PER_BLOCK;

    private final int settings;

    /** 0 for all. */
    @Nullable
    private final Value maxPerTick;

    private final boolean fluids;
    private final boolean reflow;
    private final boolean protectContainers;

    /** Null destroys outright and skips the block health module entirely. */
    @Nullable
    private final Value damage;

    /** Exponent, or {@link BlockDamage#FLAT}. */
    private final float falloff;

    public BreakBlock(int settings, @Nullable Value maxPerTick, boolean fluids, boolean reflow,
                      boolean protectContainers, @Nullable Value damage, float falloff)
    {
        this.settings = settings;
        this.maxPerTick = maxPerTick;
        this.fluids = fluids;
        this.reflow = reflow;
        this.protectContainers = protectContainers;
        this.damage = damage;
        this.falloff = falloff;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        boolean fluids = policy(config, "Fluids", "Break", "Keep", out, "Break (the default) to"
            + " carve water and lava along with the blocks, or Keep to leave them where they are");
        boolean containers = !policy(config, "Protect", "None", "Containers", out, "None (the default, and"
            + " what an ability that breaks blocks normally wants) or Containers to step around"
            + " chests and anything else holding contents no undo could give back");

        out.emit(new BreakBlock(settings(config, false),
            Bson.has(config, "MaxPerTick") ? out.value(Bson.get(config, "MaxPerTick"), "MaxPerTick", 0.0f) : null,
            fluids, Bson.bool(config, "Reflow", true), containers,
            Bson.has(config, "Damage") ? out.value(Bson.get(config, "Damage"), "Damage", 1.0f) : null,
            Bson.f(config, "Falloff", BlockDamage.FLAT)));
    }

    // ======================== SHARED PARSING ========================
    // Also read by Crater and PlaceBlock.
    /** DropItems (default false) and Quiet as one settings mask. */
    static int settings(@Nullable BsonDocument config, boolean quietByDefault)
    {
        int settings = Bson.bool(config, "DropItems", false) ? SetBlockSettings.NONE : SetBlockSettings.NO_DROP_ITEMS;
        return Bson.bool(config, "Quiet", quietByDefault) ? settings | QUIET : settings;
    }

    /**
     * A two-word policy: false only when {@code key} spells {@code other}. Any other word is a load
     * error (and reads as {@code usual}); {@code write} finishes its sentence.
     */
    static boolean policy(@Nullable BsonDocument config, String key, String usual, String other,
                          AbilityCompile out, String write)
    {
        String spelled = Bson.str(config, key, usual);
        boolean isUsual = !other.equals(spelled);
        if (isUsual && !usual.equals(spelled)) out.error(key, "'" + spelled + "' is not a policy — write " + write);
        return isUsual;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        if (ctx.hasBlock())
        {
            if (single(ctx)) ctx.worked = true;

            // The fluid layer is independent: open water is air in the block palette.
            if (this.fluids && Fluids.present(ctx.world(), ctx.blockX(), ctx.blockY(), ctx.blockZ())
                && Fluids.clear(ctx.world(), ctx.blockX(), ctx.blockY(), ctx.blockZ(), this.reflow))
                ctx.worked = true;
            return;
        }
        sweep(ctx);
    }

    /** The loop form. No falloff: a single position has no distance from an origin. */
    private boolean single(AbilityContext ctx)
    {
        World world = ctx.world();
        int x = ctx.blockX();
        int y = ctx.blockY();
        int z = ctx.blockZ();

        BlockColumn chunk = world != null ? Blocks.columnAt(world, x, z) : null;
        if (chunk == null) return false;
        if (!Blocks.breakable(world, chunk, x, y, z)) return false;
        if (this.protectContainers && Blocks.hasBlockEntity(chunk, x, y, z)) return false;

        if (this.damage != null)
        {
            long[] one = { Blocks.pack(x, y, z) };
            return BlockDamage.damageAll(world, one, 1, this.settings, this.damage.get(ctx),
                0.0, 0.0, 0.0, 0.0, BlockDamage.FLAT) > 0;
        }
        return Blocks.clear(world, x, y, z, this.settings);
    }

    /**
     * Breaks the last sweep up to the budget. Positions are packed chunk-first and sorted, so the
     * writer pays one chunk lookup per chunk. The budget skips what {@link Blocks#breakable} refuses
     * (air, cleared blocks), so a capped carve walks outward pass by pass without a resume cursor.
     */
    private void sweep(AbilityContext ctx)
    {
        QueryResult result = ctx.cast().lastQuery;
        if (result == null) return;

        int total = result.size(QueryKind.BLOCK);
        if (total == 0) return;

        World world = ctx.world();
        if (world == null) return;

        int budget = this.maxPerTick != null ? Math.round(this.maxPerTick.get(ctx)) : 0;
        if (budget <= 0 || budget > total) budget = total;

        // Scratch kept on the cast (grown, never shrunk): constructs run this several times a second.
        long[] packed = ctx.cast().blockScratch(budget);
        Chunks chunks = new Chunks(this.fluids, this.protectContainers);
        int count = budget < total && result.hasOrigin()
            ? nearest(ctx, result, world, chunks, packed, total, budget)
            : arrival(result, world, chunks, packed, total, budget);

        if (count == 0) return;

        // Chunk-groups the array for both block paths and the fluid pass.
        java.util.Arrays.sort(packed, 0, count);

        if (this.damage != null)
        {
            // Centre and radius come off the sweep; no origin leaves the damage flat.
            double range = result.hasOrigin() ? result.range() : 0.0;
            if (BlockDamage.damageAll(world, packed, count, this.settings, this.damage.get(ctx),
                result.originX(), result.originY(), result.originZ(), range, this.falloff) > 0)
                ctx.worked = true;
        }
        else if (Blocks.clearAll(world, packed, count, this.settings) > 0) ctx.worked = true;

        if (this.fluids && Fluids.clearAll(world, packed, count, this.reflow) > 0) ctx.worked = true;
    }

    /** Breakable positions in sweep order: for a sweep that fits the budget or has no origin. */
    private static int arrival(QueryResult result, World world, Chunks chunks, long[] packed,
                               int total, int budget)
    {
        int count = 0;

        for (int i = 0; i < total && count < budget; i++)
        {
            int x = result.blockX(i);
            int y = result.blockY(i);
            int z = result.blockZ(i);
            if (chunks.carvable(world, x, y, z)) packed[count++] = Blocks.pack(x, y, z);
        }
        return count;
    }

    /**
     * The {@code budget} breakable positions nearest the sweep's origin, so a budgeted carve takes
     * the shape of a ball rather than of the walk order. A counting sort over distance bands: two
     * linear passes; only order within the final band is arbitrary.
     */
    private static int nearest(AbilityContext ctx, QueryResult result, World world, Chunks chunks,
                               long[] packed, int total, int budget)
    {
        double ox = result.originX();
        double oy = result.originY();
        double oz = result.originZ();

        // Pass one counts breakable blocks per band.
        int[] counts = ctx.cast().bandScratch(MAX_BANDS + 1);
        for (int i = 0; i < total; i++)
        {
            int x = result.blockX(i);
            int y = result.blockY(i);
            int z = result.blockZ(i);
            if (!chunks.carvable(world, x, y, z)) continue;
            counts[band(x, y, z, ox, oy, oz)]++;
        }

        // The band the budget lands in, and how many of it may be taken.
        int cutoff = 0;
        int running = 0;
        while (cutoff <= MAX_BANDS && running + counts[cutoff] <= budget)
        {
            running += counts[cutoff];
            cutoff++;
        }
        int spare = budget - running;

        int count = 0;
        chunks.reset();
        for (int i = 0; i < total && count < budget; i++)
        {
            int x = result.blockX(i);
            int y = result.blockY(i);
            int z = result.blockZ(i);
            if (!chunks.carvable(world, x, y, z)) continue;

            int at = band(x, y, z, ox, oy, oz);
            if (at > cutoff) continue;
            if (at == cutoff)
            {
                if (spare <= 0) continue;
                spare--;
            }
            packed[count++] = Blocks.pack(x, y, z);
        }
        return count;
    }

    /** Distance from the sweep's origin to a block's centre, in bands, clamped to the table. */
    private static int band(int x, int y, int z, double ox, double oy, double oz)
    {
        double dx = x + 0.5 - ox;
        double dy = y + 0.5 - oy;
        double dz = z + 0.5 - oz;
        int band = (int) (Math.sqrt(dx * dx + dy * dy + dz * dz) * BANDS_PER_BLOCK);
        return band < 0 ? 0 : Math.min(band, MAX_BANDS);
    }

    /** A one-entry chunk cache; sweeps walk in spatial order, so consecutive positions share a chunk. */
    private static final class Chunks
    {
        private long key = Long.MIN_VALUE;
        @Nullable
        private BlockColumn chunk;

        /** Null when fluids are kept. */
        @Nullable
        private final Fluids.Probe probe;

        private final boolean protectContainers;

        Chunks(boolean fluids, boolean protectContainers)
        {
            this.probe = fluids ? new Fluids.Probe() : null;
            this.protectContainers = protectContainers;
        }

        void reset()
        {
            this.key = Long.MIN_VALUE;
            this.chunk = null;
            if (this.probe != null) this.probe.reset();
        }

        /** Whether either layer (block or fluid) has something worth spending the budget on. */
        boolean carvable(World world, int x, int y, int z)
        {
            long at = ChunkUtil.indexChunkFromBlock(x, z);
            if (at != this.key)
            {
                this.key = at;
                this.chunk = Blocks.columnAt(world, x, z);
            }
            if (this.chunk == null) return false;

            if (Blocks.breakable(world, this.chunk, x, y, z))
            {
                // The block-entity lookup is costly, so it only runs for real blocks when asked.
                return !this.protectContainers || !Blocks.hasBlockEntity(this.chunk, x, y, z);
            }
            return this.probe != null && this.probe.present(world, x, y, z);
        }
    }
}
