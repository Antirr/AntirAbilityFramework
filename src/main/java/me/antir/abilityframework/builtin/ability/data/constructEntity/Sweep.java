package me.antir.abilityframework.builtin.ability.data.constructEntity;

import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Orientation;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Which way a spawned structure forms, as a spawn-side override of the structure's own {@code Sweep}
 * (absent means the construct's own key decides).
 *
 * <pre>
 * "Sweep": "Aim"      // the wavefront advances along the caster's look
 * "Sweep": "Back"     // …and along the opposite of it
 * "Sweep": "Up"       // floor to roof
 * "Sweep": "Down"     // roof to floor
 * "Sweep": "World"    // always +Z, whoever cast it
 * </pre>
 *
 * <p>Changes only the write order, never the finished shape (unlike {@code Facing}, which moves blocks).
 *
 * @see Orientation
 */
public final class Sweep
{
    private static final int INHERIT = 0;
    private static final int AIM = 1;
    private static final int BACK = 2;
    private static final int UP = 3;
    private static final int DOWN = 4;
    private static final int WORLD = 5;

    public static final Sweep NONE = new Sweep(INHERIT);

    private final int mode;

    private Sweep(int mode) {
        this.mode = mode;
    }

    // ======================== AUTHORING ========================
    public static Sweep compile(@Nullable BsonValue authored, AbilityCompile out)
    {
        if (authored == null || authored.isNull()) return NONE;

        String named = Bson.asString(authored);
        int mode = named == null ? -1 : switch (named)
        {
            case "Aim" -> AIM;
            case "Back" -> BACK;
            case "Up" -> UP;
            case "Down" -> DOWN;
            case "World" -> WORLD;
            default -> -1;
        };
        if (mode < 0)
        {
            out.error("Sweep", (named == null ? "is not a word" : "'" + named + "' is not a formation"
                + " order") + " — write Aim, Back, Up, Down or World. Left out entirely, the"
                + " construct's own Sweep decides");
            return NONE;
        }
        return new Sweep(mode);
    }

    public boolean isInherited() {
        return this.mode == INHERIT;
    }

    // ======================== RESOLUTION ========================
    /** The {@link Orientation} code for a spawn looking along {@code heading}. {@code Back} negates the heading. */
    public byte resolve(@Nullable Vector3d heading)
    {
        return switch (this.mode)
        {
            case AIM -> Orientation.sweepOf(heading);
            case BACK -> Orientation.sweepOf(heading == null ? null
                : new Vector3d(-heading.x, -heading.y, -heading.z));
            case UP -> Orientation.PLUS_Y;
            case DOWN -> Orientation.MINUS_Y;
            default -> Orientation.NONE;
        };
    }

    @Override
    public String toString() {
        return "Sweep[" + this.mode + "]";
    }
}
