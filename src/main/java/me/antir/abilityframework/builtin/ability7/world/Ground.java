package me.antir.abilityframework.builtin.ability7.world;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability.data.world.BlockColumn;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.world.CraterShape;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/** What a blast does to the ground under it: the crater bowl, the roughened solid, and the pocket spared around the caster. */
public final class Ground
{
    /** Hard cap on the floor search. */
    private static final int MAX_SEARCH = 96;

    private Ground() {}

    /**
     * The floor plane for a carve centred here: with {@code search > 0}, the first solid block at or
     * below the centre (a blast goes off a block or two above the dirt), else the centre's own block.
     */
    public static int floorY(@Nullable World world, double x, double y, double z, int search)
    {
        int fy = (int) Math.floor(y);
        if (search <= 0 || world == null) return fy;
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        BlockColumn column = Blocks.columnAt(world, bx, bz);
        if (column == null) return fy;
        int lowest = Math.max(column.lowestY(), fy - Math.min(MAX_SEARCH, search));
        for (int probe = Math.min(fy, column.highestY()); probe >= lowest; probe--)
        {
            if (Blocks.isSolid(world, bx, probe, bz)) return probe;
        }
        return fy;
    }

    // ======================== CRATER ========================
    /**
     * {@code { "Depth": 4, "Radius": 8, "RimSharpness": 2.2, "RimWall": 0.6, "Platform": 0, "PlatformSkirt": 0,
     * "PlatformSteps": 0, "Floor": "Ground", "FloorSearch": 16, "FloorOffset": 0 }}. Depth per column is a
     * function of distance from the centre only (no randomness), solved once per run by
     * {@link CraterShape#profile}. RimSharpness near 2 with RimWall 0.5 is a hemisphere; a high sharpness
     * with RimWall above 1 a flat-floored quarry.
     */
    public static final class CraterSpec
    {
        public static final BuilderCodec<CraterSpec> CODEC = BuilderCodec.builder(CraterSpec.class, CraterSpec::new)
            .append(new KeyedCodec<>("Depth", Formula.CODEC), (s, v) -> s.depth = v, s -> s.depth).add()
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("RimSharpness", Formula.CODEC), (s, v) -> s.sharpness = v, s -> s.sharpness).add()
            .append(new KeyedCodec<>("RimWall", Formula.CODEC), (s, v) -> s.wall = v, s -> s.wall).add()
            .append(new KeyedCodec<>("Platform", Formula.CODEC), (s, v) -> s.platform = v, s -> s.platform).add()
            .append(new KeyedCodec<>("PlatformSkirt", Formula.CODEC), (s, v) -> s.skirt = v, s -> s.skirt).add()
            .append(new KeyedCodec<>("PlatformSteps", Formula.CODEC), (s, v) -> s.steps = v, s -> s.steps).add()
            .append(new KeyedCodec<>("Floor", Codec.STRING), (s, v) -> s.floor = v, s -> s.floor).add()
            .append(new KeyedCodec<>("FloorSearch", Codec.INTEGER), (s, v) -> s.search = v, s -> s.search).add()
            .append(new KeyedCodec<>("FloorOffset", Codec.INTEGER), (s, v) -> s.offset = v, s -> s.offset).add()
            .build();

        public Formula depth, radius, sharpness, wall, platform, skirt, steps;
        public String floor;
        public int search = 16, offset;

        public Crater link(Linker l)
        {
            if (depth == null) l.error("a Crater needs Depth");
            boolean ground = floor == null || "Ground".equals(floor);
            if (!ground && !"Centre".equals(floor) && !"Center".equals(floor)) l.error("Floor is Ground or Centre");
            return new Crater(l.expr(depth), l.optionalExpr(radius), l.expr(sharpness, Expr.of(2.2f)), l.expr(wall, Expr.of(0.6f)),
                l.expr(platform, Expr.ZERO), l.expr(skirt, Expr.ZERO), l.expr(steps, Expr.ZERO), ground ? Math.max(0, search) : 0, offset);
        }
    }

    public record Crater(Expr depth, @Nullable Expr radius, Expr sharpness, Expr wall, Expr platform, Expr skirt, Expr steps,
                         int search, int offset)
    {
        /** @param fallbackRadius the rim when none is written (the blast's own radius) */
        public CraterShape.Profile profile(EffectContext ctx, double fallbackRadius)
        {
            float rim = radius != null ? radius.eval(ctx) : (float) fallbackRadius;
            return CraterShape.profile(depth.eval(ctx), rim, sharpness.eval(ctx), wall.eval(ctx),
                platform.eval(ctx), skirt.eval(ctx), Math.round(steps.eval(ctx)));
        }

        public int floorY(@Nullable World world, double x, double y, double z) {
            return Ground.floorY(world, x, y, z, search) + offset;
        }
    }

    // ======================== SHELTER ========================
    /**
     * A pocket of ground left standing around someone, so a point-blank blast does not drop its caster into
     * the hole. gen-4's {@code Shelter}, with A7's units:
     *
     * <pre>
     * { "Radius": 1.5, "Down": 2, "Lift": 0, "Around": "Owner" }                     // the plain ellipsoid
     * { "Radius": 0.9, "Root": 1.4, "Taper": 4 }                                     // a thin pillar
     * { "Radius": 2.4, "Lift": 1, "Down": 3.1, "Root": 0.55, "Roughness": 0.35, "Grain": 2.2, "Margin": 1.6 }
     * </pre>
     *
     * <ul>
     * <li>An ellipsoid around a point {@code Lift} (default 0; gen-4's was 1) above the feet: {@code Radius}
     *     across and up, {@code Down} BLOCKS below (default the radius; gen-4 wrote it as a multiple of the
     *     radius, so a gen-4 {@code Down: 1.3} is {@code Down: "1.3 * Radius"} here).</li>
     * <li>{@code Root}: a stalk to the carve's bottom whose radius there is {@code Radius * Root} (under 1
     *     narrows, over 1 flares). Absent, the pocket floats.</li>
     * <li>{@code Roughness} (0..0.9): surface wobble as a fraction of the radius, wavelength {@code Grain}
     *     (2.5), keyed on world coordinates so repeated beats agree instead of eroding the pocket.</li>
     * <li>{@code Margin}: a shell where the carve only cracks instead of removing.</li>
     * <li>{@code Taper}: blocks over which a crater's depth (or a {@code Shape}'s floor) eases from the
     *     sheltered feet out to full, so the pocket stands on a slope rather than in a moat.</li>
     * </ul>
     */
    public static final class ShelterSpec
    {
        public static final BuilderCodec<ShelterSpec> CODEC = BuilderCodec.builder(ShelterSpec.class, ShelterSpec::new)
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Down", Formula.CODEC), (s, v) -> s.down = v, s -> s.down).add()
            .append(new KeyedCodec<>("Lift", Formula.CODEC), (s, v) -> s.lift = v, s -> s.lift).add()
            .append(new KeyedCodec<>("Around", Codec.STRING), (s, v) -> s.around = v, s -> s.around).add()
            .append(new KeyedCodec<>("Root", Formula.CODEC), (s, v) -> s.root = v, s -> s.root).add()
            .append(new KeyedCodec<>("Taper", Formula.CODEC), (s, v) -> s.taper = v, s -> s.taper).add()
            .append(new KeyedCodec<>("Roughness", Formula.CODEC), (s, v) -> s.roughness = v, s -> s.roughness).add()
            .append(new KeyedCodec<>("Grain", Formula.CODEC), (s, v) -> s.grain = v, s -> s.grain).add()
            .append(new KeyedCodec<>("Margin", Formula.CODEC), (s, v) -> s.margin = v, s -> s.margin).add()
            .build();

        Formula radius, down, lift, root, taper, roughness, grain, margin;
        String around;

        public Shelter link(Linker l)
        {
            if (radius == null) l.error("a Shelter needs Radius");
            Expr r = l.expr(radius, Expr.ONE);
            return new Shelter(r, l.expr(down, r), l.expr(lift, Expr.ZERO), BlockShape.subject(l, around == null ? "Owner" : around),
                l.optionalExpr(root), l.expr(taper, Expr.ZERO), l.expr(roughness, Expr.ZERO), l.expr(grain, Expr.of(2.5f)),
                l.expr(margin, Expr.ZERO));
        }
    }

    public record Shelter(Expr radius, Expr down, Expr lift, int subject, @Nullable Expr root, Expr taper, Expr roughness,
                          Expr grain, Expr margin)
    {
        private static final ThreadLocal<Vector3d> AT = ThreadLocal.withInitial(Vector3d::new);

        /** Evaluated for this run; null when the subject has no position or the radius is not positive. */
        @Nullable
        public Spared place(EffectContext ctx)
        {
            Vector3d at = AT.get();
            if (!ctx.position(ctx.subject(subject), at)) return null;
            float r = radius.eval(ctx);
            if (r <= 0f) return null;
            // Down is authored in blocks; the pocket's maths (gen-4's) wants it as a multiple of the radius.
            double downScale = Math.max(0.1f, down.eval(ctx)) / r;
            return new Spared(at.x, at.y + lift.eval(ctx), at.z, at.y, r, downScale,
                root == null ? -1f : Math.max(0f, root.eval(ctx)), Math.max(0f, taper.eval(ctx)),
                Math.max(0f, Math.min(0.9f, roughness.eval(ctx))), Math.max(0.5f, grain.eval(ctx)), Math.max(0f, margin.eval(ctx)));
        }
    }

    public static final int OUTSIDE = 0;
    /** Cracked shell: damage but do not remove. */
    public static final int MARGIN = 1;
    /** Inside the pocket: untouched. */
    public static final int INSIDE = 2;

    /** One evaluated shelter: gen-4's {@code Shelter.Placed}, the same maths block for block. */
    public static final class Spared
    {
        private final double cx, cy, cz, feetY;
        private final double radius, down;
        /** Negative: no stalk. */
        private final double root;
        private final double taper, roughness, grain, margin;
        /** Squared horizontal reach of pocket, stalk and margin; then plus the taper band. */
        private final double reachD2, taperD2;

        Spared(double cx, double cy, double cz, double feetY, double radius, double down, double root, double taper,
               double roughness, double grain, double margin)
        {
            this.cx = cx;
            this.cy = cy;
            this.cz = cz;
            this.feetY = feetY;
            this.radius = radius;
            this.down = down;
            this.root = root;
            this.taper = taper;
            this.roughness = roughness;
            this.grain = grain;
            this.margin = margin;
            double widest = radius * (1.0 + roughness) * Math.max(1.0, root) + margin + 1.0;
            reachD2 = widest * widest;
            double withTaper = widest + taper;
            taperD2 = withTaper * withTaper;
        }

        /** Squared horizontal distance from the axis to the column centre. */
        public double columnD2(int x, int z)
        {
            double dx = x + 0.5 - cx, dz = z + 0.5 - cz;
            return dx * dx + dz * dz;
        }

        /** Whether a column can hold any of the pocket, stalk or margin (only those pay {@link #zone}). */
        public boolean touches(double columnD2) {
            return columnD2 <= reachD2;
        }

        /** Fraction of crater depth kept beside the shelter: 0 against it, 1 past the taper, eased between. */
        public double depthScale(double columnD2)
        {
            if (taper <= 0.0 || columnD2 >= taperD2) return 1.0;
            double edge = radius * Math.max(1.0, root < 0.0 ? 1.0 : root);
            return Noise.ease((Math.sqrt(columnD2) - edge) / taper);
        }

        /**
         * The lowest Y a solid carve may reach in this column: {@code bottom} away from the pocket, rising
         * over the taper band to the sheltered feet, concave (scree) so the pocket stands on a slope. It
         * reaches the feet only at the stalk's narrowest radius, wobbled per column with the pocket's noise.
         */
        public double floorAt(int x, int z, double columnD2, double bottom)
        {
            if (taper <= 0.0 || columnD2 >= taperD2 || bottom >= feetY) return bottom;
            double edge = radius * Math.min(1.0, root < 0.0 ? 1.0 : root) * wobble(x, feetY, z);
            double u = (Math.sqrt(columnD2) - edge) / taper;
            if (u >= 1.0) return bottom;
            double scale = u <= 0.0 ? 0.0 : 1.0 - (1.0 - u) * (1.0 - u);
            return feetY - (feetY - bottom) * scale;
        }

        private double wobble(double x, double y, double z)
        {
            if (roughness <= 0.0) return 1.0;
            return 1.0 + roughness * (2.0 * Noise.at(x / grain, y / grain, z / grain) - 1.0);
        }

        /**
         * {@link #INSIDE}, {@link #MARGIN} or {@link #OUTSIDE} for a block.
         *
         * @param bottomY lowest Y the carve reaches; the stalk runs from the pocket down to it
         */
        public int zone(int x, int y, int z, int bottomY)
        {
            double dx = x + 0.5 - cx, dy = y + 0.5 - cy, dz = z + 0.5 - cz;
            double h = Math.sqrt(dx * dx + dz * dz);
            // One noise sample shared by pocket and stalk, so they meet seamlessly.
            double wobble = wobble(x, y, z);
            double vertical = dy >= 0.0 ? dy : dy / down;
            double past = Math.sqrt(h * h + vertical * vertical) - radius * wobble;
            if (root >= 0.0 && dy < 0.0)
            {
                double span = Math.max(1.0, cy - bottomY);
                double t = Math.min(1.0, -dy / span);
                past = Math.min(past, h - radius * (1.0 + (root - 1.0) * t) * wobble);
            }
            if (past <= 0.0) return INSIDE;
            if (past <= margin * wobble) return MARGIN;
            return OUTSIDE;
        }
    }

    // ======================== BLAST SOLID ========================
    /**
     * An explosion's {@code Shape}: gen-4's {@code BlastShape}, the hole as a SOLID rather than a profile.
     * {@code { "Depth": 6, "Height": 8, "Lift": 4, "Roughness": 0.2, "Grain": 4 }}: an ellipsoid around the
     * centre shifted {@code Lift} up, radius {@code Height} above and {@code Depth} below (both default the
     * blast's radius, which is also the horizontal one), its surface wobbled by {@code Roughness} (0..0.6 of
     * the radius) at wavelength {@code Grain} (4) plus a finer octave at a third of it. No floor plane: every
     * block is judged by its own distance, so the hole meets a hillside or a wall the way it meets flat
     * ground, a mid-air blast takes only what it reaches, and repeated blasts from one centre take the same
     * blocks.
     */
    public static final class BlastSpec
    {
        public static final BuilderCodec<BlastSpec> CODEC = BuilderCodec.builder(BlastSpec.class, BlastSpec::new)
            .append(new KeyedCodec<>("Depth", Formula.CODEC), (s, v) -> s.depth = v, s -> s.depth).add()
            .append(new KeyedCodec<>("Height", Formula.CODEC), (s, v) -> s.height = v, s -> s.height).add()
            .append(new KeyedCodec<>("Lift", Formula.CODEC), (s, v) -> s.lift = v, s -> s.lift).add()
            .append(new KeyedCodec<>("Roughness", Formula.CODEC), (s, v) -> s.roughness = v, s -> s.roughness).add()
            .append(new KeyedCodec<>("Grain", Formula.CODEC), (s, v) -> s.grain = v, s -> s.grain).add()
            .build();

        Formula depth, height, lift, roughness, grain;

        public Blast link(Linker l)
        {
            return new Blast(l.optionalExpr(depth), l.optionalExpr(height), l.expr(lift, Expr.ZERO), l.expr(roughness, Expr.ZERO),
                l.expr(grain, Expr.of(4f)));
        }
    }

    public record Blast(@Nullable Expr depth, @Nullable Expr height, Expr lift, Expr roughness, Expr grain)
    {
        /** Solves the solid for one blast of {@code radius}. */
        public Solid solve(EffectContext ctx, double radius)
        {
            double r = Math.max(0.5, radius);
            return new Solid(r, depth == null ? r : Math.max(0.5, depth.eval(ctx)), height == null ? r : Math.max(0.5, height.eval(ctx)),
                lift.eval(ctx), Math.max(0.0, Math.min(0.6, roughness.eval(ctx))), Math.max(1.0, grain.eval(ctx)));
        }
    }

    /** One blast's solid. Distances are normalised: 1 is the smooth surface. */
    public static final class Solid
    {
        /** Weight of the coarse octave; the fine one takes the rest. */
        private static final double COARSE = 0.7;

        public final double radius, depth, height, lift, roughness;
        private final double grain;

        Solid(double radius, double depth, double height, double lift, double roughness, double grain)
        {
            this.radius = radius;
            this.depth = depth;
            this.height = height;
            this.lift = lift;
            this.roughness = roughness;
            this.grain = grain;
        }

        /** Squared normalised horizontal distance of a column offset from the centre. */
        public double across(double ex, double ez) {
            return (ex * ex + ez * ez) / (radius * radius);
        }

        /** Normalised distance of a block offset from the lifted centre, given its {@link #across}. */
        public double reach(double across, double ey)
        {
            double vertical = ey / (ey >= 0.0 ? height : depth);
            return Math.sqrt(across + vertical * vertical);
        }

        /** Furthest the surface can wobble out, normalised. */
        public double widest() {
            return 1.0 + roughness;
        }

        /** Nearest the surface can wobble in: anything closer is inside whatever the noise. */
        public double narrowest() {
            return 1.0 - roughness;
        }

        /** The surface through this block, normalised: 1 plus the noise wobble. */
        public double surface(int x, int y, int z)
        {
            if (roughness <= 0.0) return 1.0;
            double coarse = Noise.at(x / grain, y / grain, z / grain);
            // Offset so the fine octave does not share the coarse one's lattice.
            double fineGrain = grain / 3.0;
            double fine = Noise.at(x / fineGrain + 17.31, y / fineGrain + 5.77, z / fineGrain + 41.13);
            double n = COARSE * coarse + (1.0 - COARSE) * fine;
            return 1.0 + roughness * (2.0 * n - 1.0);
        }
    }
}
