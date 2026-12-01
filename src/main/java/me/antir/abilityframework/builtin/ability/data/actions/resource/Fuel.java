package me.antir.abilityframework.builtin.ability.data.actions.resource;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Reservoir;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.Set;

/**
 * Touches a construct's {@link Reservoir} (its fuel, not the caster's resources).
 *
 * <pre>
 * { "Fuel": { "Paused": false } }                  // start the upkeep clock
 * { "Fuel": { "Add": "20 + 5 * Level" } }          // top it back up
 * { "Fuel": { "Add": "-@Cost" } }                  // spend some of it
 * { "Fuel": { "Set": "@Energy", "Rate": 0.5 } }    // refill, and halve every rate from now on
 * </pre>
 *
 * <ul>
 * <li>Not a {@code Resources} price: nothing checks it, and running it out is the outcome, not a
 *     refusal.</li>
 * <li>Pausing re-anchors on both edges so paused time is never integrated; a rate of zero does not.
 *     Domains author {@code StartPaused} and unpause with this once formed.</li>
 * </ul>
 */
public final class Fuel implements IAction
{
    private static final Set<String> KNOWN = Set.of("Add", "Set", "Paused", "Rate", "Target");

    @Nullable
    private final Value add;

    @Nullable
    private final Value set;

    @Nullable
    private final Value rate;

    /** Null leaves the pause state alone. */
    @Nullable
    private final Boolean paused;

    private final Subject subject;

    private Fuel(@Nullable Value add, @Nullable Value set, @Nullable Value rate,
                 @Nullable Boolean paused, Subject subject)
    {
        this.add = add;
        this.set = set;
        this.rate = rate;
        this.paused = paused;
        this.subject = subject;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Fuel", "is an object — see Add, Set, Paused, Rate");
            return;
        }

        for (String key : config.keySet())
        {
            if (KNOWN.contains(key) || Bson.isComment(key)) continue;
            out.error(key, "is not something Fuel declares — see Add, Set, Paused, Rate, Target");
        }

        if (Bson.has(config, "Add") && Bson.has(config, "Set"))
        {
            out.error("Set", "cannot accompany Add — one moves the value and the other replaces it,"
                + " and which happened would depend on the order this verb applied them");
            return;
        }

        if (!Bson.has(config, "Add") && !Bson.has(config, "Set")
            && !Bson.has(config, "Paused") && !Bson.has(config, "Rate"))
        {
            out.error("Fuel", "does nothing — write at least one of Add, Set, Paused, Rate");
            return;
        }

        out.emit(new Fuel(
            Bson.has(config, "Add") ? out.value(Bson.get(config, "Add"), "Fuel.Add", 0.0f) : null,
            Bson.has(config, "Set") ? out.value(Bson.get(config, "Set"), "Fuel.Set", 0.0f) : null,
            Bson.has(config, "Rate") ? out.value(Bson.get(config, "Rate"), "Fuel.Rate", 1.0f) : null,
            Bson.has(config, "Paused") ? Bson.bool(config, "Paused", false) : null,
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        Reservoir tank = ctx.getComponent(target, Reservoir.getComponentType());
        if (tank == null) return;

        long tick = ctx.tick();
        int tps = ctx.tps();

        // Rate first: a rescale re-anchors.
        if (this.rate != null) tank.setRateScale(this.rate.get(ctx), tick, tps);
        if (this.paused != null) tank.setPaused(this.paused, tick, tps);
        if (this.set != null) tank.set(this.set.get(ctx), tick, tps);
        else if (this.add != null) tank.add(this.add.get(ctx), tick, tps);

        ctx.worked = true;
    }
}
