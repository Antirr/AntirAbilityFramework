package me.antir.abilityframework.builtin.ability.data.world;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.Set;

/**
 * The hole a blast tears out of the world as a SOLID, not a profile: an ellipsoid around the blast
 * centre, its lower half squashed to {@code Depth}, its surface roughened by world-keyed noise.
 *
 * <pre>
 * { "Shape": { "Depth": 4 } }                                        // a dish under a full dome
 * { "Shape": { "Depth": 6, "Lift": 4, "Roughness": 0.2, "Grain": 4 } } // mostly above the ground
 * </pre>
 *
 * <p>Unlike {@link CraterShape} there is no floor plane. Every block is judged by its own distance from
 * the centre, so the hole meets a hillside, a wall or a slope the way it meets flat ground, a blast in
 * mid-air takes only what it reaches, and repeated blasts from one centre take the same blocks.
 *
 * <ul>
 * <li>{@code Depth}: radius below the centre; {@code Height}: above it. Both default to the blast's
 *     radius, which is also the horizontal one.</li>
 * <li>{@code Lift}: world-up shift of the centre. With {@code Depth} a little over it, a ground hit
 *     leaves a shallow rounded dish while a wall hit still bites most of a radius in.</li>
 * <li>{@code Roughness}: surface wobble as a fraction of the radius (0..0.6), wavelength {@code Grain}
 *     blocks, with a finer octave at a third of it. Keyed on world coordinates only.</li>
 * </ul>
 */
public final class BlastShape
{
    private static final Set<String> KNOWN = Set.of("Depth", "Height", "Lift", "Roughness", "Grain");

    /** Weight of the coarse octave; the fine one takes the rest. */
    private static final double COARSE = 0.7;

    /** Null borrows the blast radius. */
    @Nullable
    private final Value depth;
    @Nullable
    private final Value height;
    private final Value lift;
    private final Value roughness;
    private final Value grain;

    private BlastShape(@Nullable Value depth, @Nullable Value height, Value lift, Value roughness, Value grain)
    {
        this.depth = depth;
        this.height = height;
        this.lift = lift;
        this.roughness = roughness;
        this.grain = grain;
    }

    /** Null when absent or not an object (errors reported). */
    @Nullable
    public static BlastShape parse(@Nullable BsonDocument body, String key, String prefix, AbilityCompile out)
    {
        BsonValue authored = Bson.get(body, key);
        if (authored == null) return null;

        BsonDocument config = Bson.asDoc(authored);
        if (config == null)
        {
            out.error(key, "is an object — see Depth, Height, Lift, Roughness, Grain");
            return null;
        }

        for (String written : config.keySet())
        {
            if (KNOWN.contains(written) || Bson.isComment(written)) continue;
            out.error(written, "is not something " + prefix + " declares — see Depth, Height, Lift,"
                + " Roughness, Grain");
        }

        return new BlastShape(
            Bson.has(config, "Depth") ? out.value(Bson.get(config, "Depth"), prefix + ".Depth", 0.0f) : null,
            Bson.has(config, "Height") ? out.value(Bson.get(config, "Height"), prefix + ".Height", 0.0f) : null,
            out.value(Bson.get(config, "Lift"), prefix + ".Lift", 0.0f),
            out.value(Bson.get(config, "Roughness"), prefix + ".Roughness", 0.0f),
            out.value(Bson.get(config, "Grain"), prefix + ".Grain", 4.0f));
    }

    /** Solves the shape for one blast of {@code radius}. */
    public Solved resolve(AbilityContext ctx, double radius)
    {
        double r = Math.max(0.5, radius);
        return new Solved(r,
            this.depth == null ? r : Math.max(0.5, this.depth.get(ctx)),
            this.height == null ? r : Math.max(0.5, this.height.get(ctx)),
            this.lift.get(ctx),
            Math.max(0.0, Math.min(0.6, this.roughness.get(ctx))),
            Math.max(1.0, this.grain.get(ctx)));
    }

    /** One blast's shape, read-only. Distances are normalised: 1 is the smooth surface. */
    public static final class Solved
    {
        public final double radius;
        public final double depth;
        public final double height;
        public final double lift;
        public final double roughness;
        private final double grain;

        private Solved(double radius, double depth, double height, double lift, double roughness, double grain)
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
            return (ex * ex + ez * ez) / (this.radius * this.radius);
        }

        /** Normalised distance of a block offset from the lifted centre, given its {@link #across}. */
        public double reach(double across, double ey)
        {
            double vertical = ey / (ey >= 0.0 ? this.height : this.depth);
            return Math.sqrt(across + vertical * vertical);
        }

        /** Furthest the surface can wobble out, normalised. */
        public double widest() {
            return 1.0 + this.roughness;
        }

        /** Nearest the surface can wobble in, normalised: anything closer is inside whatever the noise. */
        public double narrowest() {
            return 1.0 - this.roughness;
        }

        /** The surface through this block, normalised: 1 plus the noise wobble. */
        public double surface(int x, int y, int z)
        {
            if (this.roughness <= 0.0) return 1.0;

            double coarse = Shelter.Placed.noise(x / this.grain, y / this.grain, z / this.grain);
            // Offset so the fine octave does not share the coarse one's lattice.
            double fineGrain = this.grain / 3.0;
            double fine = Shelter.Placed.noise(x / fineGrain + 17.31, y / fineGrain + 5.77, z / fineGrain + 41.13);
            double n = COARSE * coarse + (1.0 - COARSE) * fine;
            return 1.0 + this.roughness * (2.0 * n - 1.0);
        }
    }
}
