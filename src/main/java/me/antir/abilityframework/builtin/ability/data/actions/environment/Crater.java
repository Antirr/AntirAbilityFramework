package me.antir.abilityframework.builtin.ability.data.actions.environment;

import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability.data.world.BlockColumn;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.world.BlockDamage;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.world.CraterShape;
import me.antir.abilityframework.builtin.ability.data.world.Fluids;
import me.antir.abilityframework.builtin.ability.data.world.Shelter;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Set;

/**
 * Digs a bowl with no blast attached (a landing, a stomp). The profile ({@code Depth},
 * {@code Radius}, {@code Platform*}) is {@link CraterShape}, shared with {@code Explosion}; this verb
 * adds the terrain policy.
 *
 * <pre>
 * { "Crater": { "Depth": 3, "Radius": 7 } }
 * { "Crater": { "Depth": 6, "Radius": 14, "Platform": 4, "PlatformSkirt": 6, "PlatformSteps": 3 } }
 * { "Crater": { "Depth": 2, "Radius": 5, "Damage": 0.6, "Falloff": 2 } }
 * { "Crater": { "Depth": 2, "Radius": 5, "Shelter": { "Radius": 1.2, "Lift": 0.3, "Taper": 2 } } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Radius"} is required. There is no per-tick budget; the radius bounds the cost.</li>
 * <li>{@code "Quiet"} (default true), {@code "DropItems"}, {@code "Protect"}, {@code "Fluids"},
 *     {@code "Reflow"}, {@code "Damage"}, {@code "Falloff"}: as on {@code BreakBlock}.</li>
 * <li>{@code "Shelter"}: ground spared around the caster (or construct owner), see {@link Shelter}.
 *     Its margin takes a flat {@link #MARGIN_BITE} hit.</li>
 * <li>Centred on the loop's bound block if any, else the caster.</li>
 * </ul>
 */
public final class Crater implements IAction
{
    /** Keys on top of the shape's own fields. */
    private static final Set<String> SETTINGS = Set.of(
        "Quiet", "DropItems", "Protect", "Fluids", "Reflow", "Damage", "Falloff", "Shelter");

    private final CraterShape shape;
    private final int settings;
    private final boolean fluids;
    private final boolean reflow;
    private final boolean protectContainers;

    /** Null removes outright and skips the block health module. */
    @Nullable
    private final Value damage;

    /** Exponent, or {@link BlockDamage#FLAT}. */
    private final float falloff;

    @Nullable
    private final Shelter shelter;

    /** Block health lost in the shelter's margin (this verb has no shatter ring). */
    private static final float MARGIN_BITE = 0.5f;

    private Crater(CraterShape shape, int settings, boolean fluids, boolean reflow,
                   boolean protectContainers, @Nullable Value damage, float falloff, @Nullable Shelter shelter)
    {
        this.shelter = shelter;
        this.shape = shape;
        this.settings = settings;
        this.fluids = fluids;
        this.reflow = reflow;
        this.protectContainers = protectContainers;
        this.damage = damage;
        this.falloff = falloff;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Crater", "is an object — see Depth, Radius, Platform");
            return;
        }

        if (!Bson.has(config, "Radius"))
        {
            out.error("Radius", "a standalone crater has no blast to borrow a rim from, so it has to"
                + " say how wide it is");
            return;
        }

        boolean fluids = BreakBlock.policy(config, "Fluids", "Break", "Keep", out,
            "Break (the default, so a crater dug in a lake is a crater) or Keep to leave the water standing");
        boolean containers = !BreakBlock.policy(config, "Protect", "None", "Containers", out,
            "None (the default) or Containers to step around chests and anything else holding contents"
                + " no undo could give back");

        Shelter shelter = Shelter.parse(config, "Shelter", "Crater.Shelter", out);
        if (Bson.has(config, "Shelter") && shelter == null) return;

        CraterShape shape = CraterShape.read(config, "Crater", out, SETTINGS);
        out.emit(new Crater(shape, BreakBlock.settings(config, true), fluids,
            Bson.bool(config, "Reflow", true), containers,
            Bson.has(config, "Damage") ? out.value(Bson.get(config, "Damage"), "Crater.Damage", 1.0f) : null,
            Bson.f(config, "Falloff", BlockDamage.FLAT), shelter));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        World world = ctx.world();
        if (world == null) return;

        Vector3d centre = Explosion.centre(ctx);
        if (centre == null) return;

        // Resolved twice when a platform is wanted: the shelf test needs the rim, which the
        // shelf-less pass already gives (a shelf cannot change the radius).
        CraterShape.Profile bowl = this.shape.resolve(ctx, 0.0, false);
        if (!bowl.digs()) return;

        if (this.shape.wantsPlatform())
        {
            CraterShape.Profile withShelf =
                this.shape.resolve(ctx, 0.0, Explosion.casterInside(ctx, centre, bowl.radius()));
            if (withShelf.digs()) bowl = withShelf;
        }

        int floorY = this.shape.floorY(world, centre.x, centre.y, centre.z);
        double rim = bowl.radius();
        double rimSq = rim * rim;
        int span = (int) Math.ceil(rim);

        int baseX = (int) Math.floor(centre.x);
        int baseZ = (int) Math.floor(centre.z);

        // Null when unauthored, nobody is there, or its requirement is not met.
        Shelter.Placed ward = this.shelter == null ? null : this.shelter.place(ctx, Explosion.sorcerer(ctx));
        int lowest = Math.max(floorY - bowl.maxDepth(), Blocks.MIN_PACKED_Y);

        long[] packed = null;
        int count = 0;
        long[] cracked = null;
        int crackedCount = 0;
        long[] wet = null;
        int wetCount = 0;

        // Column-major: the profile is per column, so one chunk resolve per stack.
        for (int dx = -span; dx <= span; dx++)
        {
            int x = baseX + dx;
            for (int dz = -span; dz <= span; dz++)
            {
                int z = baseZ + dz;

                double flat = (double) dx * dx + (double) dz * dz;
                if (flat > rimSq) continue;

                int dig = bowl.onPlatform(flat) ? 0 : bowl.depthAt(flat);
                double wardD2 = ward == null ? Double.MAX_VALUE : ward.columnD2(x, z);
                if (ward != null && dig > 0) dig = (int) Math.round(dig * ward.depthScale(wardD2));
                if (dig <= 0) continue;
                boolean warded = ward != null && ward.touches(wardD2);

                BlockColumn chunk = Blocks.columnAt(world, x, z);
                if (chunk == null) continue;

                // This column's loaded sections, at any height (past them nothing can be read), within
                // what a packed position holds.
                int top = Math.min(floorY, Math.min(chunk.highestY(), Blocks.MAX_PACKED_Y));
                int bottom = Math.max(floorY - dig + 1, Math.max(chunk.lowestY(), Blocks.MIN_PACKED_Y));
                for (int y = top; y >= bottom; y--)
                {
                    int zone = warded ? ward.zone(x, y, z, lowest) : Shelter.OUTSIDE;
                    if (zone == Shelter.INSIDE) continue;
                    if (zone == Shelter.MARGIN)
                    {
                        if (Blocks.breakable(world, chunk, x, y, z)
                            && !(this.protectContainers && Blocks.hasBlockEntity(chunk, x, y, z)))
                        {
                            cracked = Explosion.room(cracked, crackedCount);
                            cracked[crackedCount++] = Blocks.pack(x, y, z);
                        }
                        continue;
                    }

                    if (Blocks.breakable(world, chunk, x, y, z)
                        && !(this.protectContainers && Blocks.hasBlockEntity(chunk, x, y, z)))
                    {
                        packed = Explosion.room(packed, count);
                        packed[count++] = Blocks.pack(x, y, z);
                    }

                    if (this.fluids && Fluids.present(world, x, y, z))
                    {
                        wet = Explosion.room(wet, wetCount);
                        wet[wetCount++] = Blocks.pack(x, y, z);
                    }
                }
            }
        }

        if (count > 0)
        {
            Arrays.sort(packed, 0, count);
            if (this.damage == null)
            {
                if (Blocks.clearAll(world, packed, count, this.settings) > 0) ctx.worked = true;
            }
            else
            {
                // Measured from the floor plane, not the (possibly airborne) centre, so the gradient
                // runs along the ground.
                double reach = Math.max(rim, bowl.maxDepth());
                if (BlockDamage.damageAll(world, packed, count, this.settings,
                    this.damage.get(ctx), centre.x, floorY, centre.z, reach, this.falloff) > 0)
                {
                    ctx.worked = true;
                }
            }
        }

        if (crackedCount > 0)
        {
            Arrays.sort(cracked, 0, crackedCount);
            if (BlockDamage.damageAll(world, cracked, crackedCount, this.settings,
                MARGIN_BITE, centre.x, floorY, centre.z, rim, BlockDamage.FLAT) > 0)
            {
                ctx.worked = true;
            }
        }

        if (wetCount > 0)
        {
            Arrays.sort(wet, 0, wetCount);
            Fluids.clearAll(world, wet, wetCount, this.reflow);
        }
    }
}
