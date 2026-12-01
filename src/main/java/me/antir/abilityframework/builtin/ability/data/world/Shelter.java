package me.antir.abilityframework.builtin.ability.data.world;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.effect.ApplyEffect;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDefs;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.Set;

/**
 * A pocket of terrain a carve leaves alone around a person (the carving construct's owner, else the
 * caster), unlike {@code CraterShape}'s {@code Platform}, which is centred on the bowl.
 *
 * <pre>
 * { "Shelter": { "Radius": 0.9, "Lift": 0, "Root": 1.4, "Taper": 4,
 *                "Requires": { "Component": "Infinity" } } }          // a thin pillar, only under Infinity
 * { "Shelter": { "Radius": 2.4, "Lift": 1, "Down": 1.3, "Root": 0.55,
 *                "Roughness": 0.35, "Grain": 2.2, "Margin": 1.6 } }     // an organic bubble on a root
 * </pre>
 *
 * <ul>
 * <li>An ellipsoid around a point {@code Lift} above the feet: {@code Radius} across and up,
 *     {@code Radius * Down} below.</li>
 * <li>{@code Root}: a stalk to the carve's bottom with radius {@code Radius * Root} there (under 1
 *     narrows, over 1 flares). Absent, the pocket floats.</li>
 * <li>{@code Roughness}: surface noise as a fraction of radius, wavelength {@code Grain}. Keyed on world
 *     coordinates only, so repeated beats agree instead of eroding the pocket.</li>
 * <li>{@code Margin}: a shell where the carve only cracks (shatter ring) instead of removing.</li>
 * <li>{@code Taper}: blocks over which crater depth eases from zero against the pocket to full.</li>
 * <li>{@code Requires}: {@code Component}, {@code Marker} or {@code Effect} the sheltered entity must
 *     wear, else no shelter.</li>
 * </ul>
 */
public final class Shelter
{
    private static final Set<String> KNOWN = Set.of(
        "Radius", "Lift", "Down", "Root", "Taper", "Roughness", "Grain", "Margin", "Requires");

    private final Value radius;
    private final Value lift;
    private final Value down;
    /** Null: no stalk. */
    @Nullable
    private final Value root;
    private final Value taper;
    private final Value roughness;
    private final Value grain;
    private final Value margin;

    @Nullable
    private final ComponentType<EntityStore, ?> requiredComponent;
    private final int requiredMarker;
    private final int requiredEffect;

    private Shelter(Value radius, Value lift, Value down, @Nullable Value root, Value taper,
                    Value roughness, Value grain, Value margin,
                    @Nullable ComponentType<EntityStore, ?> requiredComponent, int requiredMarker, int requiredEffect)
    {
        this.radius = radius;
        this.lift = lift;
        this.down = down;
        this.root = root;
        this.taper = taper;
        this.roughness = roughness;
        this.grain = grain;
        this.margin = margin;
        this.requiredComponent = requiredComponent;
        this.requiredMarker = requiredMarker;
        this.requiredEffect = requiredEffect;
    }

    /** Null when the key is absent or broken (errors reported). */
    @Nullable
    public static Shelter parse(@Nullable BsonDocument body, String key, String prefix, AbilityCompile out)
    {
        BsonValue authored = Bson.get(body, key);
        if (authored == null) return null;

        BsonDocument config = Bson.asDoc(authored);
        if (config == null)
        {
            out.error(key, "is an object — see Radius, Lift, Root, Taper, Requires");
            return null;
        }

        for (String written : config.keySet())
        {
            if (KNOWN.contains(written) || Bson.isComment(written)) continue;
            out.error(written, "is not something " + prefix + " declares — see Radius, Lift, Down, Root,"
                + " Taper, Roughness, Grain, Margin, Requires");
        }
        if (!Bson.has(config, "Radius"))
        {
            out.error("Radius", "a shelter needs to know how much room to leave");
            return null;
        }

        ComponentType<EntityStore, ?> component = null;
        int marker = -1;
        int effect = Integer.MIN_VALUE;
        BsonDocument requires = Bson.asDoc(Bson.get(config, "Requires"));
        if (Bson.has(config, "Requires"))
        {
            if (requires == null || requires.isEmpty())
            {
                out.error("Requires", "names what the sheltered entity must wear — { \"Component\": ... },"
                    + " { \"Marker\": ... } or { \"Effect\": ... }");
                return null;
            }
            String componentName = Bson.str(requires, "Component", null);
            String markerName = Bson.str(requires, "Marker", null);
            String effectName = Bson.str(requires, "Effect", null);
            if (componentName != null)
            {
                AbilityVocabulary.ComponentSpec<?> spec = AbilityVocabulary.component(componentName);
                if (spec == null)
                {
                    out.error("Requires", "'" + componentName + "' is not a registered component; the ones"
                        + " that are: " + String.join(", ", AbilityVocabulary.componentNames()));
                    return null;
                }
                component = spec.type();
            }
            if (markerName != null) marker = MarkerDefs.id(markerName);
            if (effectName != null)
            {
                effect = ApplyEffect.indexOf(effectName);
                if (effect == Integer.MIN_VALUE)
                {
                    out.error("Requires", "'" + effectName + "' is not an entity effect");
                    return null;
                }
            }
        }

        return new Shelter(
            out.value(Bson.get(config, "Radius"), prefix + ".Radius", 1.0f),
            out.value(Bson.get(config, "Lift"), prefix + ".Lift", 1.0f),
            out.value(Bson.get(config, "Down"), prefix + ".Down", 1.0f),
            Bson.has(config, "Root") ? out.value(Bson.get(config, "Root"), prefix + ".Root", 1.0f) : null,
            out.value(Bson.get(config, "Taper"), prefix + ".Taper", 0.0f),
            out.value(Bson.get(config, "Roughness"), prefix + ".Roughness", 0.0f),
            out.value(Bson.get(config, "Grain"), prefix + ".Grain", 2.5f),
            out.value(Bson.get(config, "Margin"), prefix + ".Margin", 0.0f),
            component, marker, effect);
    }

    /** Null when nobody to shelter, {@code Requires} is unmet, or the radius is non-positive. */
    @Nullable
    public Placed place(AbilityContext ctx, @Nullable Ref<EntityStore> who)
    {
        if (who == null || !who.isValid()) return null;
        if (!wears(ctx, who)) return null;

        TransformComponent transform = ctx.getStore().getComponent(who, TransformComponent.getComponentType());
        if (transform == null) return null;

        float r = this.radius.get(ctx);
        if (r <= 0.0f) return null;

        var feet = transform.getPosition();
        return new Placed(feet.x, feet.y + this.lift.get(ctx), feet.z, feet.y, r,
            Math.max(0.1f, this.down.get(ctx)),
            this.root == null ? -1.0f : Math.max(0.0f, this.root.get(ctx)),
            Math.max(0.0f, this.taper.get(ctx)),
            Math.max(0.0f, Math.min(0.9f, this.roughness.get(ctx))),
            Math.max(0.5f, this.grain.get(ctx)),
            Math.max(0.0f, this.margin.get(ctx)));
    }

    private boolean wears(AbilityContext ctx, Ref<EntityStore> who)
    {
        if (this.requiredComponent != null && ctx.getStore().getComponent(who, this.requiredComponent) == null)
            return false;
        if (this.requiredMarker >= 0 && !Marks.has(ctx.getStore(), who, this.requiredMarker, ctx.tick()))
            return false;
        if (this.requiredEffect != Integer.MIN_VALUE)
        {
            EffectControllerComponent controller =
                ctx.getStore().getComponent(who, EffectControllerComponent.getComponentType());
            if (controller == null) return false;
            for (int index : controller.getActiveEffectIndexes())
            {
                if (index == this.requiredEffect) return true;
            }
            return false;
        }
        return true;
    }

    public static final int OUTSIDE = 0;
    /** Cracked shell: damage but do not remove. */
    public static final int MARGIN = 1;
    /** Inside the pocket: untouched. */
    public static final int INSIDE = 2;

    /** A shelter solved for one carve. */
    public static final class Placed
    {
        private final double cx;
        private final double cy;
        private final double cz;
        private final double feetY;
        private final float radius;
        private final float down;
        /** Negative: no stalk. */
        private final float root;
        private final float taper;
        private final float roughness;
        private final float grain;
        private final float margin;
        /** Squared horizontal reach of pocket, stalk and margin. */
        private final double reachD2;
        /** Plus the taper band. */
        private final double taperD2;

        private Placed(double cx, double cy, double cz, double feetY, float radius, float down, float root,
                       float taper, float roughness, float grain, float margin)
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
            this.reachD2 = widest * widest;
            double withTaper = widest + taper;
            this.taperD2 = withTaper * withTaper;
        }

        /** Squared horizontal distance from the axis to the column centre. */
        public double columnD2(int x, int z)
        {
            double dx = x + 0.5 - this.cx;
            double dz = z + 0.5 - this.cz;
            return dx * dx + dz * dz;
        }

        public boolean touches(double columnD2) {
            return columnD2 <= this.reachD2;
        }

        /** Fraction of crater depth kept beside the shelter: 0 against it, 1 past the taper, eased between. */
        public double depthScale(double columnD2)
        {
            if (this.taper <= 0.0f || columnD2 >= this.taperD2) return 1.0;
            double edge = this.radius * Math.max(1.0, this.root < 0.0f ? 1.0 : this.root);
            return CraterShape.ease((Math.sqrt(columnD2) - edge) / this.taper);
        }

        /**
         * The lowest Y a solid carve ({@link BlastShape}) may reach in this column: {@code bottom} away
         * from the pocket, rising over the taper band to the sheltered feet, so the pocket stands on a
         * slope rather than in a moat.
         *
         * <ul>
         * <li>The floor reaches the feet only at the stalk's NARROWEST radius; past it, {@link #zone}'s
         *     stalk decides, so a flaring {@code Root} reads as a flared column and a narrowing one as a
         *     bubble on a root. Held out to the widest, the floor buried both in a plain cylinder.</li>
         * <li>That radius wobbles per column with the pocket's own noise, so the footprint is not a
         *     lathe-turned circle.</li>
         * <li>The slope is concave (scree): steep against the column, levelling out onto the floor. An
         *     ease that is also flat at the top leaves a shelf around the feet.</li>
         * </ul>
         */
        public double floorAt(int x, int z, double columnD2, double bottom)
        {
            if (this.taper <= 0.0f || columnD2 >= this.taperD2 || bottom >= this.feetY) return bottom;

            double edge = this.radius * Math.min(1.0f, this.root < 0.0f ? 1.0f : this.root) * wobble(x, this.feetY, z);
            double u = (Math.sqrt(columnD2) - edge) / this.taper;
            if (u >= 1.0) return bottom;

            double scale = u <= 0.0 ? 0.0 : 1.0 - (1.0 - u) * (1.0 - u);
            return this.feetY - (this.feetY - bottom) * scale;
        }

        /** The surface scale at a point: 1 plus the noise wobble ({@code Roughness} of the radius). */
        private double wobble(double x, double y, double z)
        {
            if (this.roughness <= 0.0f) return 1.0;
            return 1.0 + this.roughness * (2.0 * noise(x / this.grain, y / this.grain, z / this.grain) - 1.0);
        }

        /**
         * {@link #INSIDE}, {@link #MARGIN} or {@link #OUTSIDE} for a block.
         *
         * @param bottomY lowest Y the carve reaches; the stalk tapers from the anchor down to it
         */
        public int zone(int x, int y, int z, int bottomY)
        {
            double dx = x + 0.5 - this.cx;
            double dy = y + 0.5 - this.cy;
            double dz = z + 0.5 - this.cz;
            double h = Math.sqrt(dx * dx + dz * dz);

            // One noise sample shared by pocket and stalk, so they meet seamlessly.
            double wobble = wobble(x, y, z);

            double surface = this.radius * wobble;
            double vertical = dy >= 0.0 ? dy : dy / this.down;
            // Beyond the pocket's surface, in blocks (negative inside).
            double past = Math.sqrt(h * h + vertical * vertical) - surface;

            if (this.root >= 0.0f && dy < 0.0)
            {
                double span = Math.max(1.0, this.cy - bottomY);
                double t = Math.min(1.0, -dy / span);
                double stalk = this.radius * (1.0 + (this.root - 1.0) * t) * wobble;
                past = Math.min(past, h - stalk);
            }

            if (past <= 0.0) return INSIDE;
            if (past <= this.margin * wobble) return MARGIN;
            return OUTSIDE;
        }

        /** Smooth value noise in [0, 1], keyed on world coordinates only. Shared with {@link BlastShape}. */
        static double noise(double x, double y, double z)
        {
            int x0 = (int) Math.floor(x);
            int y0 = (int) Math.floor(y);
            int z0 = (int) Math.floor(z);
            double fx = CraterShape.ease(x - x0);
            double fy = CraterShape.ease(y - y0);
            double fz = CraterShape.ease(z - z0);

            double c000 = lattice(x0, y0, z0);
            double c100 = lattice(x0 + 1, y0, z0);
            double c010 = lattice(x0, y0 + 1, z0);
            double c110 = lattice(x0 + 1, y0 + 1, z0);
            double c001 = lattice(x0, y0, z0 + 1);
            double c101 = lattice(x0 + 1, y0, z0 + 1);
            double c011 = lattice(x0, y0 + 1, z0 + 1);
            double c111 = lattice(x0 + 1, y0 + 1, z0 + 1);

            double x00 = c000 + (c100 - c000) * fx;
            double x10 = c010 + (c110 - c010) * fx;
            double x01 = c001 + (c101 - c001) * fx;
            double x11 = c011 + (c111 - c011) * fx;
            double y0v = x00 + (x10 - x00) * fy;
            double y1v = x01 + (x11 - x01) * fy;
            return y0v + (y1v - y0v) * fz;
        }

        private static double lattice(int x, int y, int z)
        {
            long h = x * 0x9E3779B97F4A7C15L ^ y * 0xC2B2AE3D27D4EB4FL ^ z * 0x165667B19E3779F9L;
            h ^= h >>> 33;
            h *= 0xFF51AFD7ED558CCDL;
            h ^= h >>> 33;
            return (h >>> 11) * 0x1.0p-53;
        }
    }
}
