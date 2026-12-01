package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * {@code $Signal.<Channel>}: a number from the event a reaction is answering.
 *
 * <pre>
 * { "Require": "$Signal.Angle &lt; 70" }                        // only hits from the front
 * { "Require": "$Signal.Amount &gt; Stat.Max.Health * 0.2" }
 * </pre>
 *
 * <p>0 outside a reaction and for a channel the signal did not set. {@link Stage#TICK}, not
 * {@code CAST}: channels differ per event, so the scratch must not cache them.
 */
public final class SignalTerm implements Term
{
    public static final Binder BINDER = args ->
    {
        if (args == null || args.isEmpty()) return null;

        int channel = MarkerSignal.channel(args);
        // Unknown channel: a link error, not a formula reading 0 forever.
        return channel < 0 ? null : new SignalTerm(channel);
    };

    private final int channel;

    private SignalTerm(int channel) {
        this.channel = channel;
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        MarkerSignal.Signal signal = context.signal();
        return signal == null ? 0.0f : signal.get(this.channel);
    }
}
