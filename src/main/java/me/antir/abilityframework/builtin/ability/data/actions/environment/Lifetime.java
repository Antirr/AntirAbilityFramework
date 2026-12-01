package me.antir.abilityframework.builtin.ability.data.actions.environment;

import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Moves a standing construct's clock.
 *
 * <pre>
 * { "Lifetime": 3 }
 * { "Lifetime": { "Add": 3, "Max": 24 } }
 * { "Lifetime": { "Set": 12 } }
 * </pre>
 *
 * <ul>
 * <li>Acts on the running construct (the caster inside its own lists, or the held one inside a
 *     {@code Tell}); a no-op on anything else.</li>
 * <li>{@code "Add"} (and the scalar form) adds to the remainder; {@code "Set"} re-arms from now.
 *     Prefer {@code Add} for feeds: {@code Set} can be looped into immortality.</li>
 * <li>{@code "Max"} caps the result but never shortens a construct already past it.</li>
 * <li>A construct with no lifetime stays permanent under either form.</li>
 * </ul>
 */
public final class Lifetime implements IAction
{
    /** Exactly one of {@code add} and {@code set} is non-null. */
    @Nullable
    private final Value add;

    @Nullable
    private final Value set;

    @Nullable
    private final Value max;

    public Lifetime(@Nullable Value add, @Nullable Value set, @Nullable Value max)
    {
        this.add = add;
        this.set = set;
        this.max = max;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        // A scalar is an Add; Set must be spelled out.
        if (Bson.isScalar(body))
        {
            out.emit(new Lifetime(out.value(body, "Lifetime", 0.0f), null, null));
            return;
        }

        BsonDocument config = Bson.asDoc(body);
        boolean hasAdd = Bson.has(config, "Add");
        boolean hasSet = Bson.has(config, "Set");

        if (hasAdd && hasSet)
        {
            out.error("Add", "write either \"Add\" or \"Set\" — one moves what is left, the other"
                + " re-arms the whole clock, and a lifetime cannot do both at once");
            return;
        }
        if (!hasAdd && !hasSet)
        {
            out.error("Lifetime", "says nothing to do — give it an Add (seconds onto what is left)"
                + " or a Set (seconds from now)");
            return;
        }

        out.emit(new Lifetime(
            hasAdd ? out.value(Bson.get(config, "Add"), "Add", 0.0f) : null,
            hasSet ? out.value(Bson.get(config, "Set"), "Set", 0.0f) : null,
            Bson.has(config, "Max") ? out.value(Bson.get(config, "Max"), "Max", 0.0f) : null));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        ConstructEntity construct = ctx.getStore()
            .getComponent(ctx.getCasterRef(), ConstructEntity.getComponentType());
        if (construct == null) return;

        float cap = this.max != null ? this.max.get(ctx) : 0.0f;

        if (this.set != null)
        {
            // As a delta through extend(), so "forever stays forever" applies to Set too.
            float target = this.set.get(ctx);
            if (cap > 0.0f && target > cap) target = cap;
            construct.extend(target - construct.secondsLeft(ctx.tick(), ctx.tps()), 0.0f,
                ctx.tick(), ctx.tps());
        }
        else if (this.add != null)
        {
            construct.extend(this.add.get(ctx), cap, ctx.tick(), ctx.tps());
        }

        ctx.worked = true;
    }
}
