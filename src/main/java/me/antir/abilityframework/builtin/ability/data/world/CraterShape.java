package me.antir.abilityframework.builtin.ability.data.world;

import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.Set;

/**
 * The shape a heavy thing leaves in the ground: a bowl with a rim, and optionally a pillar of the
 * old ground still standing in the middle of it.
 *
 * <pre>
 * { "Crater": { "Depth": 4 } }
 * { "Crater": { "Depth": 5, "Radius": 12, "RimSharpness": 12, "RimWall": 1.3 } }
 * { "Crater": { "Depth": 4, "Platform": 3, "PlatformSkirt": 5, "PlatformSteps": 3 } }
 * { "Crater": { "Depth": 3, "Floor": "Ground", "FloorSearch": 12 } }
 * </pre>
 *
 * <p>A column's dig depth as a function of its distance from the centre only (so repeat blasts agree
 * and the ground settles). Shared by {@code Explosion}, the {@code Crater} verb and the domain carve.
 *
 * <ul>
 * <li>{@code Depth}: depth at the middle below the floor plane. {@code RimSharpness}: how far out the
 *     pit floor holds before the wall. {@code RimWall}: how steepness spreads between floor and lip.</li>
 * <li>{@code Platform}: radius of a flat shelf of old ground left at the centre, with
 *     {@code PlatformSkirt} blocks of slope (Hermite eased, seamless) broken into
 *     {@code PlatformSteps} ledges. Absolute sizes, so deeper craters leave taller shelves. Keeps a
 *     caster from falling into their own crater.</li>
 * <li>{@code PlatformWhen}: {@code CasterInside} (default; caller decides "inside") or {@code Always}.
 *     The domain builds a {@link Profile} directly, unconditionally.</li>
 * <li>{@code Floor}: {@code Ground} (default) searches down up to {@code FloorSearch} for the first solid
 *     block (blasts go off above the dirt); none found means the centre, which digs nothing.
 *     {@code Centre} pins it. {@code FloorOffset} shifts either.</li>
 * <li>No randomness: per-column rolls read as debris, not a crater.</li>
 * </ul>
 */
public final class CraterShape
{
    private static final Set<String> KNOWN = Set.of(
        "Depth", "Radius", "RimSharpness", "RimWall",
        "Platform", "PlatformSkirt", "PlatformSteps", "PlatformWhen",
        "Floor", "FloorOffset", "FloorSearch");

    /** Hard cap on the floor search. */
    private static final int MAX_SEARCH = 96;

    private final Value depth;
    /** Null borrows the caller's radius. */
    @Nullable
    private final Value radius;
    private final Value rimSharpness;
    private final Value rimWall;
    private final Value platform;
    private final Value platformSkirt;
    private final Value platformSteps;

    /** {@code PlatformWhen: "CasterInside"} (default). */
    private final boolean platformNeedsCaster;
    private final boolean fromGround;
    private final int floorOffset;
    private final int floorSearch;

    private CraterShape(Value depth, @Nullable Value radius, Value rimSharpness, Value rimWall,
                        Value platform, Value platformSkirt, Value platformSteps,
                        boolean platformNeedsCaster, boolean fromGround, int floorOffset, int floorSearch)
    {
        this.platformNeedsCaster = platformNeedsCaster;
        this.depth = depth;
        this.radius = radius;
        this.rimSharpness = rimSharpness;
        this.rimWall = rimWall;
        this.platform = platform;
        this.platformSkirt = platformSkirt;
        this.platformSteps = platformSteps;
        this.fromGround = fromGround;
        this.floorOffset = floorOffset;
        this.floorSearch = floorSearch;
    }

    /**
     * Reads the sub-object under {@code key}, or null when absent or invalid (errors reported).
     *
     * @param prefix diagnostic name, e.g. {@code "Explosion.Crater"}
     */
    @Nullable
    public static CraterShape parse(@Nullable BsonDocument body, String key, String prefix, AbilityCompile out)
    {
        BsonValue authored = Bson.get(body, key);
        if (authored == null) return null;

        BsonDocument config = Bson.asDoc(authored);
        if (config == null)
        {
            out.error(key, "is an object — see Depth, Radius, Platform");
            return null;
        }
        return read(config, prefix, out, Set.of());
    }

    /**
     * From a document that is the crater itself.
     *
     * @param alsoKnown the caller's own keys in the same object, exempt from the unknown-key check
     */
    public static CraterShape read(BsonDocument config, String prefix, AbilityCompile out, Set<String> alsoKnown)
    {
        for (String written : config.keySet())
        {
            if (KNOWN.contains(written) || alsoKnown.contains(written) || Bson.isComment(written)) continue;
            out.error(written, "is not something " + prefix + " declares — see Depth, Radius,"
                + " RimSharpness, RimWall, Platform, PlatformSkirt, PlatformSteps, Floor,"
                + " FloorOffset, FloorSearch");
        }

        String floor = Bson.str(config, "Floor", "Ground");
        boolean fromGround = "Ground".equalsIgnoreCase(floor);
        if (!fromGround && !"Centre".equalsIgnoreCase(floor))
        {
            out.error("Floor", Bson.badWord(floor, "Floor", new String[] { "Centre", "Ground" }));
        }

        String when = Bson.str(config, "PlatformWhen", "CasterInside");
        boolean needsCaster = !"Always".equalsIgnoreCase(when);
        if (needsCaster && !"CasterInside".equalsIgnoreCase(when))
        {
            out.error("PlatformWhen",
                Bson.badWord(when, "PlatformWhen", new String[] { "CasterInside", "Always" }));
        }

        return new CraterShape(
            out.value(Bson.get(config, "Depth"), prefix + ".Depth", 2.0f),
            Bson.has(config, "Radius") ? out.value(Bson.get(config, "Radius"), prefix + ".Radius", 0.0f) : null,
            out.value(Bson.get(config, "RimSharpness"), prefix + ".RimSharpness", 12.0f),
            out.value(Bson.get(config, "RimWall"), prefix + ".RimWall", 1.3f),
            out.value(Bson.get(config, "Platform"), prefix + ".Platform", 0.0f),
            out.value(Bson.get(config, "PlatformSkirt"), prefix + ".PlatformSkirt", 6.0f),
            out.value(Bson.get(config, "PlatformSteps"), prefix + ".PlatformSteps", 0.0f),
            needsCaster,
            fromGround,
            Bson.i(config, "FloorOffset", 0),
            Math.min(MAX_SEARCH, Math.max(0, Bson.i(config, "FloorSearch", 16))));
    }

    /**
     * Solves the profile for this cast.
     *
     * @param fallbackRadius the rim when no {@code Radius} was written (e.g. the blast radius)
     */
    public Profile resolve(AbilityContext ctx, double fallbackRadius, boolean casterInside)
    {
        float rim = this.radius == null ? (float) fallbackRadius : this.radius.get(ctx);

        // A platform of zero is the no-shelf case.
        boolean shelf = casterInside || !this.platformNeedsCaster;
        return profile(this.depth.get(ctx), rim,
            this.rimSharpness.get(ctx), this.rimWall.get(ctx),
            shelf ? this.platform.get(ctx) : 0.0f, this.platformSkirt.get(ctx),
            Math.round(this.platformSteps.get(ctx)));
    }

    /** The floor plane for a carve centred here (see {@code Floor}). */
    public int floorY(@Nullable World world, double centreX, double centreY, double centreZ)
    {
        int y = (int) Math.floor(centreY);
        if (this.fromGround && world != null)
        {
            int x = (int) Math.floor(centreX);
            int z = (int) Math.floor(centreZ);
            // Bounded by the column's loaded sections, at any height: isSolid answers solid for a
            // missing section, so probing past them would find a floor in the void.
            BlockColumn column = Blocks.columnAt(world, x, z);
            if (column == null) return y + this.floorOffset;

            int floor = Math.max(column.lowestY(), y - this.floorSearch);
            for (int probe = Math.min(y, column.highestY()); probe >= floor; probe--)
            {
                if (Blocks.isSolid(world, x, probe, z))
                {
                    y = probe;
                    break;
                }
            }
        }
        return y + this.floorOffset;
    }

    /** Lets callers skip the caster-inside test when no gated platform is authored. */
    public boolean wantsPlatform() {
        return this.platformNeedsCaster && !this.platform.isConstantZero();
    }

    // ======================== THE MATH ========================
    /** Solved once per carve, then read-only. */
    public static Profile profile(float depth, float radius, float rimSharpness, float rimWall,
                                  float platform, float platformSkirt, int platformSteps)
    {
        return new Profile(depth, radius, Math.max(1.0f, rimSharpness), Math.max(0.05f, rimWall),
            Math.max(0.0f, platform), Math.max(0.0f, platformSkirt), Math.max(0, platformSteps));
    }

    /** Clamped Hermite ease, zero slope at both ends. */
    static double ease(double u)
    {
        if (u <= 0.0) return 0.0;
        if (u >= 1.0) return 1.0;
        return u * u * (3.0 - 2.0 * u);
    }

    /**
     * The bowl solved to depth per column. The curve is inverted once into a squared radius per whole
     * block of depth, so per-voxel queries are a compare or two; only the skirt band evaluates the curve.
     */
    public static final class Profile
    {
        private final float dent;
        private final float radius;
        private final float rimSharpness;
        private final float rimWall;
        private final float platform;
        private final float platformSkirt;
        private final int platformSteps;

        /** Squared radius at which the bowl gives up each whole block of depth. */
        private final double[] ringD2;
        private final int maxDepth;

        /** Shelf band in squared distance: inside loses nothing, outside uses rings, between uses the curve. */
        private final double shelfInnerD2;
        private final double shelfOuterD2;

        private Profile(float dent, float radius, float rimSharpness, float rimWall,
                        float platform, float platformSkirt, int platformSteps)
        {
            this.dent = dent;
            this.radius = radius;
            this.rimSharpness = rimSharpness;
            this.rimWall = rimWall;
            this.platform = platform;
            this.platformSkirt = platformSkirt;
            this.platformSteps = platformSteps;

            double craterD2 = (double) radius * radius;
            this.maxDepth = dent > 0.0f && radius > 0.0f ? Math.round(dent) : 0;
            this.ringD2 = solveRings(this.maxDepth, dent, craterD2, rimSharpness, rimWall);

            if (platform > 0.0f)
            {
                double outer = platform + platformSkirt;
                this.shelfInnerD2 = (double) platform * platform;
                this.shelfOuterD2 = outer * outer;
            }
            else
            {
                // No shelf: every column is outside it.
                this.shelfInnerD2 = -1.0;
                this.shelfOuterD2 = -1.0;
            }
        }

        /**
         * For each depth {@code n}, the squared distance where the bowl term reaches {@code (n - 0.5) /
         * dent}: invert the wall exponent by its reciprocal and the sharpness by {@code 2/sharpness}
         * (it was applied to a squared distance).
         */
        private static double[] solveRings(int maxDepth, float dent, double craterD2,
                                           float sharpness, float wall)
        {
            double[] rings = new double[maxDepth + 1];
            for (int n = 1; n <= maxDepth; n++)
            {
                double bowl = Math.min(1.0, (n - 0.5) / dent);
                double inner = Math.pow(bowl, 1.0 / wall);
                rings[n] = Math.pow(Math.max(0.0, 1.0 - inner), 2.0 / sharpness) * craterD2;
            }
            return rings;
        }

        /** Depth by ring lookup, from the outermost ring in (most columns exit after one compare). */
        private int ringDepth(double d2)
        {
            int n = 0;
            while (n < this.maxDepth && d2 <= this.ringD2[n + 1]) n++;
            return n;
        }

        /**
         * Blocks this column loses below the floor plane, from its squared horizontal distance. Zero on
         * the shelf, outside the rim, or for an empty profile.
         */
        public int depthAt(double d2)
        {
            if (this.maxDepth <= 0) return 0;

            // Shelf first, so a zero-length skirt still gives a hard-edged shelf.
            if (d2 <= this.shelfInnerD2) return 0;
            if (d2 >= this.shelfOuterD2) return ringDepth(d2);

            // Skirt band: shelf and bowl blend as fractions. rimSharpness holds the floor broad
            // (a quarry, not a dish); rimWall under 1 steepens the wall toward a near-vertical lip.
            // (An ease here would widen the top belts, backwards for a crater.)
            double r2 = (double) this.radius * this.radius;
            if (d2 >= r2) return 0;

            double bowl = Math.pow(1.0 - Math.pow(d2 / r2, this.rimSharpness * 0.5), this.rimWall);
            double shelf = ease(1.0 - (Math.sqrt(d2) - this.platform) / this.platformSkirt);
            double drop = 1.0 - shelf;
            // Quantising the drop (not the depth) gives flat ledges that stay put as depth grows;
            // ceil puts the first column past the shelf on the first step.
            if (this.platformSteps > 0 && drop > 0.0)
            {
                drop = Math.ceil(drop * this.platformSteps) / this.platformSteps;
            }
            return (int) Math.round(this.dent * bowl * drop);
        }

        /**
         * Whether the column is on the shelf. Distinct from {@link #depthAt}'s zero outside the rim:
         * callers must not let other carving (shatter rings) touch the shelf.
         */
        public boolean onPlatform(double d2) {
            return this.maxDepth > 0 && d2 <= this.shelfInnerD2;
        }

        public int maxDepth() {
            return this.maxDepth;
        }

        public float radius() {
            return this.radius;
        }

        public boolean digs() {
            return this.maxDepth > 0 && this.radius > 0.0f;
        }
    }
}
