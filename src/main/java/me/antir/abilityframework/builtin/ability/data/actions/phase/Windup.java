package me.antir.abilityframework.builtin.ability.data.actions.phase;

import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * A timed wait that ignores the input (unlike a {@link Charge}) and can be interrupted, failing the
 * move (unlike a {@link Delay}).
 */
public final class Windup implements Parking
{
    private final Value duration;
    private final boolean interruptable;

    public Windup(Value duration, boolean interruptable)
    {
        this.duration = duration;
        this.interruptable = interruptable;
    }

    /** {@code { "Windup": 0.5 }} or {@code { "Windup": { "Time": 0.5, "Interruptable": false } }}. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        Value duration = out.value(Bson.primary(body, "Time"), "Time", 0.0f);
        int pc = out.emit(new Windup(duration, Bson.bool(config, "Interruptable", true)));
        out.tag(pc, Bson.str(entry, "Tag", ""));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        AbilityCast.Duration schedule = ctx.duration();
        schedule.endTick = ctx.tick() + ctx.ticks(this.duration.get(ctx));
        schedule.interruptable = this.interruptable;
        ctx.park();
    }

    @Override
    public void advance(AbilityContext ctx)
    {
        AbilityCast.Duration schedule = ctx.duration();
        long tick = ctx.tick();
        schedule.fraction = schedule.clockFraction(tick);
        if (tick >= schedule.endTick) ctx.run();
    }
}
