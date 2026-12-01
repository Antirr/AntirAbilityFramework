package me.antir.abilityframework.builtin.ability.data.actions.phase;

import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.function.IntConsumer;

/**
 * A sustained output that runs only while held.
 *
 * <ul>
 * <li>Ends on release, on its maximum {@code Duration}, or when a pulse body stops the cast (an
 *     unpaid upkeep at the head of the pulse).</li>
 * <li>{@code Duration} 0 means until released.</li>
 * </ul>
 */
public final class Channel implements Parking
{
    private final Value duration;
    private final Value interval;
    private final boolean interruptable;

    /** A stop here ends the channel. */
    private final ActionList onPulse;
    /** Runs when a pulse could not complete, before the cast ends. */
    private final ActionList onStop;

    public Channel(Value duration, Value interval, boolean interruptable, ActionList onPulse, ActionList onStop)
    {
        this.duration = duration;
        this.interval = interval;
        this.interruptable = interruptable;
        this.onPulse = onPulse;
        this.onStop = onStop;
    }

    /** {@code { "Channel": { "Duration": 6, "Interval": 0.5, "Do": [ … ] }, "Fail": [ … ] }}. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        Value duration = out.value(Bson.primary(body, "Duration"), "Duration", 0.0f);
        Value interval = out.value(Bson.get(config, "Interval"), "Interval", 1.0f);
        boolean interruptable = Bson.bool(config, "Interruptable", true);

        // The pulse is CERTAIN, so its upkeep gates the cast. Fail is not: pricing the wind-down into
        // the gate would refuse the ability.
        int pc = out.emit(new Channel(duration, interval, interruptable,
            out.block(Bson.get(config, "Do"), "Do", AbilityCompile.Reach.CERTAIN),
            out.block(Bson.get(entry, "Fail"), "Fail")));
        out.tag(pc, Bson.str(entry, "Tag", ""));
    }

    @Override
    public void declare(IntConsumer out)
    {
        this.onPulse.declare(out);
        this.onStop.declare(out);
    }

    @Override
    public boolean readsHold() {
        return true;
    }

    /** Always: a channel ends on release whatever its {@code Duration}. */
    @Override
    public boolean wantsHold() {
        return true;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        AbilityCast.Duration schedule = ctx.duration();
        long now = ctx.tick();
        int durationTicks = ctx.ticks(this.duration.get(ctx));

        // 0 = endless. The end is measured from the channel's own (possibly back-dated) start, but
        // pulses are not back-dated, so no beat is credited that nobody stood through.
        schedule.endTick = durationTicks > 0
            ? Math.max(schedule.startTick + durationTicks, now + 1) : Long.MAX_VALUE;
        schedule.pulseTicks = Math.max(1, ctx.ticks(this.interval.get(ctx)));
        schedule.nextPulseTick = now + schedule.pulseTicks;
        schedule.interruptable = this.interruptable;
        ctx.park();
    }

    @Override
    public void advance(AbilityContext ctx)
    {
        AbilityCast.Duration schedule = ctx.duration();
        long tick = ctx.tick();

        if (tick >= schedule.nextPulseTick)
        {
            schedule.nextPulseTick += schedule.pulseTicks;
            ctx.flow = AbilityContext.RUN;

            // Per-second rates inside the pulse scale by its length. Restored, not cleared: the
            // closing list runs outside the pulse.
            float outerPulse = ctx.setPulseSeconds(schedule.pulseTicks / (float) Math.max(1, ctx.tps()));
            boolean completed = this.onPulse.run(ctx);
            ctx.setPulseSeconds(outerPulse);

            if (!completed)
            {
                // The pulse already set the flow; clear it so the closing list can run, then end.
                ctx.flow = AbilityContext.RUN;
                this.onStop.run(ctx);
                ctx.stop(AbilityContext.END_UNPAID);
                return;
            }
            ctx.flow = AbilityContext.PARK;
        }

        schedule.fraction = schedule.clockFraction(tick);

        // Release and cancel both complete the channel (only the reason differs): the teardown is
        // ordinary code after the phase and must run. A charge, by contrast, stops on cancel.
        if (!ctx.inputHeld())
        {
            ctx.endReason = ctx.cast().inputCancelled
                ? AbilityContext.END_INTERRUPTED : AbilityContext.END_RELEASED;
            ctx.run();
            return;
        }
        if (schedule.endTick != Long.MAX_VALUE && tick >= schedule.endTick) ctx.run();
    }
}
