package me.antir.abilityframework.builtin.ability.data.actions.marker;

import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Changes a number belonging to the event a reaction is reacting to.
 *
 * <pre>
 * { "SetSignal": { "Amount": "$Signal.Amount * $Amp" } }     // this mark amplifies what lands on it
 * { "SetSignal": { "Amount": "$Signal.Amount - 8" } }        // flat mitigation
 * { "SetSignal": { "Amount": 0 } }                           // a hit that arrives for nothing
 * </pre>
 *
 * The write half of {@code $Signal.<Channel>}.
 *
 * <ul>
 * <li>On {@code Damaged} and {@code Dealt} the raiser writes {@code Amount} back onto the damage
 *     event; reactions run in the filter stage, before health moves.</li>
 * <li>Each formula sees the current channel value, so marks compose in row order.</li>
 * <li>{@code Amount} 0 is a hit for no damage, which downstream still sees; {@code Cancel} removes the
 *     event.</li>
 * </ul>
 */
public final class SetSignal implements IAction
{
    private final int[] channels;
    private final Value[] values;

    private SetSignal(int[] channels, Value[] values)
    {
        this.channels = channels;
        this.values = values;
    }

    /** {@code { "SetSignal": { "Amount": … } }} */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (config == null || config.isEmpty())
        {
            out.error("SetSignal", "names the channels to change, like { \"Amount\": \"$Signal.Amount * 0.5\" }");
            return;
        }

        List<Integer> channels = new ArrayList<>();
        List<Value> values = new ArrayList<>();
        for (Map.Entry<String, BsonValue> field : config.entrySet())
        {
            if (Bson.isComment(field.getKey())) continue;

            int channel = MarkerSignal.channel(field.getKey());
            if (channel < 0)
            {
                out.error(field.getKey(), "there is no room left for another signal channel");
                continue;
            }
            channels.add(channel);
            values.add(out.value(field.getValue(), "SetSignal." + field.getKey(), 0.0f));
        }
        if (channels.isEmpty()) return;

        out.emit(new SetSignal(channels.stream().mapToInt(Integer::intValue).toArray(),
            values.toArray(Value.EMPTY_ARRAY)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        MarkerSignal.Signal signal = ctx.signal();
        if (signal == null) return;

        // In order, each resolved against what the previous write left.
        for (int i = 0; i < this.channels.length; i++)
            signal.set(this.channels[i], this.values[i].get(ctx));
    }
}
