package me.antir.abilityframework.builtin.ability.data.constructEntity.area;

import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.Set;

/**
 * Compiles an authored {@code Area} block into an {@link AreaDefinition} at load.
 *
 * <pre>
 * "Area": {
 *   "Shape":    "Sphere",           // Sphere (default), Box, Cylinder
 *   "Radius":   "$Radius",          // resolved against the SPAWNER, then stamped
 *   "Height":   4,                  // half-height; Box and Cylinder only
 *   "Interval": 0.5,                // seconds between sweeps
 *   "IncludeOwner": false,          // whether the carrier counts as an occupant
 *   "Require":  "Enemy",            // what an entity must satisfy to count at all
 *   "OnEnter":  [ … ],              // ordinary action lists; Target is the entity
 *   "OnLeave":  [ … ],
 *   "OnStay":   [ … ]
 * }
 * </pre>
 *
 * <ul>
 * <li>An area sits at its carrier's transform; it moves only if the carrier does (no {@code Follow}).</li>
 * <li>{@code Require} filters membership, not just hooks: a failing entity is not an occupant, is not in
 *     {@code Query.Inside}, and never fires enter or leave.</li>
 * </ul>
 */
public final class AreaCompiler
{
    private static final Set<String> KNOWN = Set.of(
        "Shape", "Radius", "Height", "Interval", "IncludeOwner", "Require",
        "OnEnter", "OnLeave", "OnStay");

    private static final float MAX_INTERVAL = 30.0f;

    private static final float MIN_INTERVAL = 0.05f;

    private AreaCompiler() {}

    /**
     * Compiles one area block on the caller's open compiler, so it keeps the host construct's param
     * scope ({@code "@Radius"}).
     *
     * @param name intern name: a file's own id, or {@code "Construct/<id>"} for one written inline
     * @return null when the block says nothing usable
     */
    @Nullable
    public static AreaDefinition compile(String name, @Nullable BsonValue authored, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(authored);
        if (config == null)
        {
            out.error("Area", "is an object — see Shape, Radius, Interval, OnEnter");
            return null;
        }

        for (String key : config.keySet())
        {
            if (KNOWN.contains(key) || Bson.isComment(key)) continue;
            out.error(key, "is not something an area declares — see Shape, Radius, Height, Interval,"
                + " IncludeOwner, Require, OnEnter, OnLeave, OnStay");
        }

        if (!Bson.has(config, "Radius"))
        {
            out.error("Radius", "an area needs a radius to enclose anything");
            return null;
        }

        out.push("Area");
        try
        {
            byte shape = AreaShape.compile(config, out);
            Value radius = out.value(Bson.get(config, "Radius"), "Radius", 0.0f);

            // Box/Cylinder height defaults to the radius.
            Value height = AreaShape.usesHeight(shape)
                ? (Bson.has(config, "Height") ? out.value(Bson.get(config, "Height"), "Height", 0.0f) : radius)
                : null;

            Value interval = Bson.has(config, "Interval")
                ? out.value(Bson.get(config, "Interval"), "Interval", 0.5f)
                : Value.constant(0.5f);

            // Only a plain number is checked here; formulas are clamped at attach in Area.arm.
            float authoredInterval = Bson.f(config, "Interval", 0.5f);
            if (Bson.has(config, "Interval") && Bson.get(config, "Interval").isNumber())
            {
                if (authoredInterval < MIN_INTERVAL)
                    out.error("Interval", "is faster than " + MIN_INTERVAL + "s — sweeping every tick is"
                        + " what an interval exists to avoid; use a construct pulse if you need that");
                else if (authoredInterval > MAX_INTERVAL)
                    out.error("Interval", "is slower than " + MAX_INTERVAL + "s — an occupant could walk"
                        + " through and out again unseen");
            }

            boolean includeOwner = Bson.bool(config, "IncludeOwner", false);

            // Shape numbers above resolve in the attaching cast and may use its scratch. The hooks
            // below run per occupant on Program.EMPTY (AreaSystems), so they must be detached.
            out.beginDetached();
            Predicate require;
            ActionList onEnter;
            ActionList onLeave;
            ActionList onStay;
            try
            {
                require = Bson.has(config, "Require")
                    ? out.predicate(Bson.get(config, "Require"), "Require")
                    : null;

                onEnter = out.block(Bson.get(config, "OnEnter"), "OnEnter");
                onLeave = out.block(Bson.get(config, "OnLeave"), "OnLeave");
                onStay = out.block(Bson.get(config, "OnStay"), "OnStay");
            }
            finally
            {
                out.endDetached();
            }

            return new AreaDefinition(name, AreaDefs.id(name), shape, radius, height, interval,
                includeOwner, require, onEnter, onLeave, onStay);
        }
        finally
        {
            out.pop();
        }
    }

}
