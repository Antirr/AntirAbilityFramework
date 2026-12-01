package me.antir.abilityframework.builtin.ability.data.constructEntity.area;

import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;

import javax.annotation.Nullable;

/**
 * The region an {@link me.antir.abilityframework.builtin.ability.components.constructEntities.Area} covers,
 * as a point-containment predicate (unlike {@code VolumeSource}, which walks block positions).
 *
 * <ul>
 * <li>Occupancy is measured to the entity origin (feet), not its bounding box: someone leaning over the
 *     wall from outside is not inside.</li>
 * <li>Entry tests the true extent, exit tests {@link #EXIT_SLACK} beyond it, so boundary jitter does not
 *     strobe enter/leave marks.</li>
 * </ul>
 */
public final class AreaShape
{
    public static final byte SPHERE = 0;
    public static final byte BOX = 1;
    public static final byte CYLINDER = 2;

    /** Blocks past the extent an occupant must get before it counts as having left. */
    public static final float EXIT_SLACK = 0.5f;

    private AreaShape() {}

    /** -1 when unknown. */
    public static byte kindOf(@Nullable String name)
    {
        if (name == null) return -1;
        return switch (name)
        {
            case "Sphere" -> SPHERE;
            case "Box" -> BOX;
            case "Cylinder" -> CYLINDER;
            default -> -1;
        };
    }

    public static String nameOf(byte kind)
    {
        return switch (kind)
        {
            case BOX -> "Box";
            case CYLINDER -> "Cylinder";
            default -> "Sphere";
        };
    }

    public static boolean usesHeight(byte kind) {
        return kind == BOX || kind == CYLINDER;
    }

    /**
     * Whether an offset from the centre is inside.
     *
     * @param grow {@link #EXIT_SLACK} for "has an occupant left", zero for "has someone entered"
     */
    public static boolean contains(byte kind, float radius, float height, double dx, double dy, double dz, float grow)
    {
        double r = radius + grow;
        if (r <= 0.0) return false;

        return switch (kind)
        {
            case BOX -> Math.abs(dx) <= r && Math.abs(dz) <= r && Math.abs(dy) <= height + grow;
            case CYLINDER -> dx * dx + dz * dz <= r * r && Math.abs(dy) <= height + grow;
            default -> dx * dx + dy * dy + dz * dz <= r * r;
        };
    }

    /** Gather radius for the spatial query (the shape's diagonal plus slack), narrowed afterwards by {@link #contains}. */
    public static double sweepRadius(byte kind, float radius, float height)
    {
        double r = radius + EXIT_SLACK;
        double h = height + EXIT_SLACK;
        return switch (kind)
        {
            case BOX -> Math.sqrt(r * r + r * r + h * h);
            case CYLINDER -> Math.sqrt(r * r + h * h);
            default -> r;
        };
    }

    /** Reads {@code Shape}; an unknown name is reported and falls back to a sphere. */
    public static byte compile(@Nullable BsonDocument config, AbilityCompile out)
    {
        String spelled = Bson.str(config, "Shape", "Sphere");
        byte kind = kindOf(spelled);
        if (kind < 0)
        {
            out.error("Shape", "'" + spelled + "' is not a shape — write Sphere, Box or Cylinder");
            return SPHERE;
        }

        if (!usesHeight(kind) && Bson.has(config, "Height"))
            out.error("Height", "a sphere's height is its radius; write Cylinder or Box to set one");

        return kind;
    }
}
