package me.antir.abilityframework.data.movement;

import com.hypixel.hytale.protocol.MovementSettings;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The vocabulary an author uses to name a piece of {@link MovementSettings} — every tunable the
 * engine has, plus a handful of GROUPS for the ones nobody wants to spell one at a time.
 *
 * <h2>Why the table is reflected rather than written out</h2>
 * {@code MovementSettings} is the engine's, it carries sixty-odd public fields, and it gains and
 * loses them between Hytale builds. A hand-written accessor list would be sixty pairs of lambdas
 * that a server update silently makes wrong in two directions at once: a field the engine ADDED is
 * unauthorable until somebody notices, and a field it REMOVED stops the framework compiling. Both
 * are worse than a reflected table, which gains the new field the day it appears and turns the
 * removed one into a load error naming the ability that still asks for it.
 *
 * <p>Reflection costs nothing where it is used. Names resolve to INDICES once, at asset-compile
 * time; what runs per resolve is an array read and a {@code Field.setFloat} on a public field of a
 * public class, and a resolve happens when an override changes, not per tick per player.
 *
 * <h2>What is deliberately not here</h2>
 * {@code fly} is a {@link com.hypixel.hytale.protocol.FlyMode}, not a number, and is excluded by the
 * float/boolean filter rather than by name. Granting flight is a gamemode's business and the engine
 * rewrites the field from the gamemode on several paths — an ability that "granted" it would be
 * fighting whichever of them ran last. The flight SPEEDS are ordinary fields and are covered.
 *
 * <p>Swimming is thinner than it looks: the only per-entity swim tunable is {@code swimJumpForce}.
 * Swim speeds live on {@link com.hypixel.hytale.protocol.FluidFXMovementSettings}, which is a
 * property of the FLUID asset and not of the entity moving through it, so there is nothing here to
 * scale for "swim faster" and no honest way to fake one.
 */
public final class MovementFields
{
    /** A {@code float} field: may be multiplied, added to or set. */
    public static final byte FLOAT = 0;
    /** A {@code boolean} field: may only be set, where any non-zero amount means true. */
    public static final byte BOOL = 1;

    private static final Field[] FIELDS;
    private static final String[] NAMES;
    private static final byte[] KINDS;
    /** Lower-cased name — field or group — to the indices it covers. */
    private static final Map<String, int[]> LOOKUP;

    static
    {
        List<Field> found = new ArrayList<>();
        for (Field field : MovementSettings.class.getFields())
        {
            if (Modifier.isStatic(field.getModifiers()) || Modifier.isFinal(field.getModifiers())) continue;
            if (field.getType() == float.class || field.getType() == boolean.class) found.add(field);
        }
        // Sorted so an index means the same thing on every run of the same build. Nothing persists
        // one, but a stable order makes a log line comparable between two servers.
        found.sort((a, b) -> a.getName().compareTo(b.getName()));

        FIELDS = found.toArray(new Field[0]);
        NAMES = new String[FIELDS.length];
        KINDS = new byte[FIELDS.length];
        LOOKUP = new HashMap<>();

        for (int i = 0; i < FIELDS.length; i++)
        {
            NAMES[i] = FIELDS[i].getName();
            KINDS[i] = FIELDS[i].getType() == boolean.class ? BOOL : FLOAT;
            LOOKUP.put(NAMES[i].toLowerCase(Locale.ROOT), new int[] { i });
        }

        // ======================== GROUPS ========================
        // One name for the several fields that always move together. Every one of these is spellable
        // field by field; the group exists because "slow them down while charging" is one idea, and
        // making an author write six multipliers for it invites them to forget the fifth.
        group("Speed", "baseSpeed");
        group("Walk", "forwardWalkSpeedMultiplier", "backwardWalkSpeedMultiplier", "strafeWalkSpeedMultiplier");
        group("Run", "forwardRunSpeedMultiplier", "backwardRunSpeedMultiplier", "strafeRunSpeedMultiplier");
        group("Sprint", "forwardSprintSpeedMultiplier");
        group("Crouch", "forwardCrouchSpeedMultiplier", "backwardCrouchSpeedMultiplier", "strafeCrouchSpeedMultiplier");
        group("Ground", "forwardWalkSpeedMultiplier", "backwardWalkSpeedMultiplier", "strafeWalkSpeedMultiplier",
            "forwardRunSpeedMultiplier", "backwardRunSpeedMultiplier", "strafeRunSpeedMultiplier",
            "forwardSprintSpeedMultiplier", "forwardCrouchSpeedMultiplier", "backwardCrouchSpeedMultiplier",
            "strafeCrouchSpeedMultiplier");
        group("Air", "airSpeedMultiplier", "comboAirSpeedMultiplier");
        group("Fly", "horizontalFlySpeed", "verticalFlySpeed");
        group("Climb", "climbSpeed", "climbSpeedLateral", "climbUpSprintSpeed", "climbDownSprintSpeed");
        group("Jump", "jumpForce");
        group("Swim", "swimJumpForce");
    }

    private MovementFields() {} // Utility class

    /**
     * Names a set of fields, skipping any the running engine does not have.
     *
     * <p>Skipping rather than failing: a group is the framework's own convenience, and an engine that
     * renamed one of its members should cost that member rather than the whole group and every
     * ability using it. A group left with nothing is not registered at all, so it reports as an
     * unknown name — which is the truth.
     */
    private static void group(String name, String... fieldNames)
    {
        int[] indices = new int[fieldNames.length];
        int count = 0;
        for (String fieldName : fieldNames)
        {
            int index = indexOf(fieldName);
            if (index >= 0) indices[count++] = index;
        }
        if (count > 0) LOOKUP.put(name.toLowerCase(Locale.ROOT), Arrays.copyOf(indices, count));
    }

    private static int indexOf(String fieldName)
    {
        int[] found = LOOKUP.get(fieldName.toLowerCase(Locale.ROOT));
        return found != null && found.length == 1 ? found[0] : -1;
    }

    /** How many distinct fields there are — the width of a resolve's scratch. */
    public static int count() {
        return FIELDS.length;
    }

    /**
     * The fields an authored name covers, or null when it names nothing.
     *
     * <p>Case-insensitive, so {@code BaseSpeed}, {@code baseSpeed} and {@code basespeed} are one
     * name. The returned array is SHARED — read it, never write it.
     */
    @Nullable
    public static int[] resolve(@Nullable String name) {
        return name == null || name.isEmpty() ? null : LOOKUP.get(name.toLowerCase(Locale.ROOT));
    }

    /** The engine's own spelling of a field. What an error message shows. */
    public static String name(int index) {
        return NAMES[index];
    }

    /** {@link #FLOAT} or {@link #BOOL}. */
    public static byte kind(int index) {
        return KINDS[index];
    }

    public static float get(MovementSettings settings, int index)
    {
        try
        {
            return KINDS[index] == BOOL
                ? (FIELDS[index].getBoolean(settings) ? 1.0f : 0.0f)
                : FIELDS[index].getFloat(settings);
        }
        catch (IllegalAccessException impossible)
        {
            // Public field of a public class. Reachable only if the engine stops making it one, in
            // which case the field behaves as though it were already at its default.
            return 0.0f;
        }
    }

    public static void set(MovementSettings settings, int index, float value)
    {
        try
        {
            if (KINDS[index] == BOOL) FIELDS[index].setBoolean(settings, value != 0.0f);
            else FIELDS[index].setFloat(settings, value);
        }
        catch (IllegalAccessException impossible)
        {
            // As above: nothing to do but leave the field where it was.
        }
    }

    /** Every field name that resolves, for the second half of a load error. */
    public static String known()
    {
        List<String> names = new ArrayList<>(Arrays.asList(NAMES));
        names.sort(String::compareTo);
        return String.join(", ", names);
    }
}
