package me.antir.abilityframework.builtin.ability.data.actions.marker;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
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
 * Tells somebody's marks that something happened.
 *
 * <pre>
 * { "Signal": "Parried" }
 * { "Signal": { "Name": "Broken", "Target": "Target", "Force": "$Output * 2" } }
 * </pre>
 *
 * <ul>
 * <li>Any key besides {@code Name} and {@code Target} is a channel, read in the reaction as
 *     {@code $Signal.<Key>}. Channels are a small shared table; a mistyped name reads as 0.</li>
 * <li>Not cancellable: there is no event behind it. A reaction answers by writing a channel back.</li>
 * </ul>
 */
public final class Raise implements IAction
{
    private final int signalId;
    private final Subject subject;
    private final int[] channels;
    private final Value[] values;

    private Raise(int signalId, Subject subject, int[] channels, Value[] values)
    {
        this.signalId = signalId;
        this.subject = subject;
        this.channels = channels;
        this.values = values;
    }

    /** {@code { "Signal": "Parried" }}, or the object form with channels. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String name = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Name", null);
        if (name == null || name.isEmpty())
        {
            out.error("Name", "a Signal names what happened");
            return;
        }

        List<Integer> channels = new ArrayList<>();
        List<Value> values = new ArrayList<>();
        if (config != null)
        {
            for (Map.Entry<String, BsonValue> field : config.entrySet())
            {
                if (Bson.isComment(field.getKey())) continue;
                if (field.getKey().equals("Name") || field.getKey().equals("Target")) continue;

                int channel = MarkerSignal.channel(field.getKey());
                if (channel < 0)
                {
                    out.error(field.getKey(), "there is no room left for another signal channel;"
                        + " reuse one of " + MarkerSignal.CHANNEL_NAMES.size() + " already in use");
                    continue;
                }
                channels.add(channel);
                values.add(out.value(field.getValue(), "Signal." + field.getKey(), 0.0f));
            }
        }

        out.emit(new Raise(MarkerSignal.intern(name), Subject.of(config, "Target", out, Subject.Caster),
            channels.stream().mapToInt(Integer::intValue).toArray(), values.toArray(Value.EMPTY_ARRAY)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        CommandBuffer<EntityStore> commands = ctx.commandBuffer();
        if (target == null || commands == null) return;

        // Allocated per raise: a reaction can re-enter this shared instruction through a cast it
        // started. The caster is the signal's other side, reachable from the reaction as Target.
        MarkerSignal.Signal signal = new MarkerSignal.Signal().reset(this.signalId, ctx.getCasterRef(), false);
        for (int i = 0; i < this.channels.length; i++)
            signal.set(this.channels[i], this.values[i].get(ctx));

        Marks.raise(commands, target, ctx.tick(), ctx.tps(), signal);
    }
}
