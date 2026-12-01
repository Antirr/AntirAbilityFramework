package me.antir.abilityframework.builtin.ability.data.query.sources;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * The {@code "At"} of a {@code Sphere} or {@code Volume}: whose position a world sweep is measured
 * from, so sweeps inside a loop can centre on each victim.
 *
 * <pre>
 * { "Query": { "Volume": { "Shape": "Cylinder", "Radius": 2, "Height": 4, "At": "Target" } } }
 * </pre>
 *
 * <ul>
 * <li>Same words as a spawn's {@code At} ({@code Caster}, {@code Target}, {@code Hit}), but resolves
 *     to the eye, not the feet as
 *     {@link me.antir.abilityframework.builtin.ability.data.constructEntity.Placement} does.</li>
 * <li>{@code Target} with nothing seeded falls back to the caster (a visibly wrong sweep is easier to
 *     trace than an empty one).</li>
 * </ul>
 */
public final class SweepOrigin
{
    /** The sweeper's own eye (default). */
    public static final int CASTER = 0;

    /** The seeded subject's eye, falling back to the caster. */
    public static final int TARGET = 1;

    /** Where a sweep met the subject, falling back as {@link #TARGET}. */
    public static final int HIT = 2;

    private SweepOrigin() {}

    /** Reads {@code At}; an unrecognised spelling is a load error. */
    public static int compile(@Nullable BsonDocument config, AbilityCompile out)
    {
        String authored = Bson.str(config, "At", null);
        if (authored == null || authored.isEmpty()) return CASTER;

        if ("Caster".equalsIgnoreCase(authored)) return CASTER;
        if ("Target".equalsIgnoreCase(authored)) return TARGET;
        if ("Hit".equalsIgnoreCase(authored)) return HIT;

        out.error("At", "'" + authored + "' is not a sweep origin; write \"Caster\", \"Target\""
            + " or \"Hit\"");
        return CASTER;
    }

    @Nullable
    public static Vector3d of(AbilityContext ctx, int at)
    {
        if (at == HIT && ctx.hasHit()) return new Vector3d(ctx.hitX(), ctx.hitY(), ctx.hitZ());

        if (at != CASTER)
        {
            Vector3d victim = Aim.originOf(ctx, Subject.Target.resolve(ctx));
            if (victim != null) return victim;
        }
        return Aim.origin(ctx);
    }
}
