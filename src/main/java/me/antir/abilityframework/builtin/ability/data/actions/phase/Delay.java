package me.antir.abilityframework.builtin.ability.data.actions.phase;

import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/** A plain wait: like {@link Windup} but not tied to a press and never interruptable. */
public final class Delay implements Parking
{
    private final Value duration;

    public Delay(Value duration) {
        this.duration = duration;
    }

    /** {@code { "Delay": 0.5 }} or {@code { "Delay": { "Time": 0.5 } }}. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        Value duration = out.value(Bson.primary(body, "Time"), "Time", 0.0f);
        int pc = out.emit(new Delay(duration));
        out.tag(pc, Bson.str(entry, "Tag", ""));
    }

    /**
     * Zero does not park at all: {@code CardPacingCheck} and other readers count a zero delay as zero
     * ticks, and a one-tick park would silently eat combat-card pacing margin.
     */
    @Override
    public void execute(AbilityContext ctx)
    {
        int ticks = ctx.ticks(this.duration.get(ctx));
        if (ticks <= 0) return;

        AbilityCast.Duration schedule = ctx.duration();
        schedule.endTick = ctx.tick() + ticks;
        schedule.interruptable = false;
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
