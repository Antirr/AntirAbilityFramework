package me.antir.abilityframework.builtin.ability.data.constructEntity;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One end behaviour and the {@link EndReason}s it answers to. Actions are written once; each reason
 * carries a scale published as {@code $EndScale} (and the reason as {@code $EndReason}), both ordinary
 * registered keys.
 *
 * <pre>
 * "OnEnd": [
 *   { "On": { "Expired": 1.0, "Depleted": 0.4 },
 *     "Do": { "Explosion": { "Radius": "2.5 * $EndScale",
 *                            "Damage": "3.0 * $Output * $EndScale" } } },
 *   { "On": { "Released": 1.0 }, "Do": { "Notify": "Beam stopped" } },
 *   { "Always": true,            "Do": { "StopAnimation": { "Animation": "Charge" } } }
 * ]
 * </pre>
 *
 * <p>A reason absent from {@code On} does not fire the handler. {@code Always} fires on every reason at
 * scale 1.
 */
public final class EndHandler
{
    public static final EndHandler[] EMPTY_ARRAY = new EndHandler[0];

    /** Scale per reason, indexed by {@link EndReason}; NaN = this handler ignores that reason. */
    private final float[] scaleByReason;
    private final boolean always;
    private final ActionList actions;

    private EndHandler(float[] scaleByReason, boolean always, ActionList actions)
    {
        this.scaleByReason = scaleByReason;
        this.always = always;
        this.actions = actions != null ? actions : ActionList.EMPTY;
    }

    public static EndHandler always(ActionList actions) {
        return new EndHandler(null, true, actions);
    }

    /** @param scaleByReason indexed by {@link EndReason}; NaN for a reason this handler ignores */
    public static EndHandler on(float[] scaleByReason, ActionList actions)
    {
        float[] table = new float[EndReason.COUNT];
        java.util.Arrays.fill(table, Float.NaN);
        if (scaleByReason != null)
        {
            System.arraycopy(scaleByReason, 0, table, 0, Math.min(scaleByReason.length, table.length));
        }
        return new EndHandler(table, false, actions);
    }

    // ======================== AUTHORING ========================
    /** Reads an authored {@code OnEnd} list. Bodies are blocks: the construct is being removed. */
    public static EndHandler[] compileAll(@Nullable BsonValue authored, AbilityCompile out)
    {
        List<BsonValue> entries = Bson.asList(authored);
        if (entries.isEmpty()) return EMPTY_ARRAY;

        List<EndHandler> handlers = new ArrayList<>(entries.size());
        out.push("OnEnd");
        try
        {
            for (int i = 0; i < entries.size(); i++)
            {
                BsonDocument config = Bson.asDoc(entries.get(i));
                if (config == null)
                {
                    out.error("[" + i + "]", "an end handler is an object with On or Always, and a Do");
                    continue;
                }

                out.push("[" + i + "]");
                try
                {
                    ActionList actions = out.block(Bson.get(config, "Do"), "Do", AbilityCompile.Reach.CONDITIONAL);
                    if (Bson.bool(config, "Always", false))
                    {
                        handlers.add(always(actions));
                        continue;
                    }

                    BsonDocument on = Bson.doc(config, "On");
                    if (on == null || on.isEmpty())
                    {
                        out.error("On", "names no reason; write \"Always\": true for one that answers to every reason");
                        continue;
                    }

                    float[] scales = new float[EndReason.COUNT];
                    java.util.Arrays.fill(scales, Float.NaN);
                    for (Map.Entry<String, BsonValue> reason : on.entrySet())
                    {
                        if (Bson.isComment(reason.getKey())) continue;

                        byte parsed = EndReason.parse(reason.getKey());
                        if (parsed < 0)
                        {
                            out.error("On", "'" + reason.getKey() + "' is not an end reason");
                            continue;
                        }
                        scales[parsed] = Bson.asFloat(reason.getValue(), 1.0f);
                    }
                    handlers.add(on(scales, actions));
                }
                finally
                {
                    out.pop();
                }
            }
        }
        finally
        {
            out.pop();
        }
        return handlers.isEmpty() ? EMPTY_ARRAY : handlers.toArray(EMPTY_ARRAY);
    }

    public boolean handles(byte reason)
    {
        if (this.always) return true;
        if (reason < 0 || reason >= this.scaleByReason.length) return false;
        return !Float.isNaN(this.scaleByReason[reason]);
    }

    public float scaleFor(byte reason)
    {
        if (this.always) return 1.0f;
        if (reason < 0 || reason >= this.scaleByReason.length) return 1.0f;
        float scale = this.scaleByReason[reason];
        return Float.isNaN(scale) ? 1.0f : scale;
    }

    public ActionList actions() {
        return this.actions;
    }

    /** Runs every handler that answers to a reason, publishing {@code $EndScale}/{@code $EndReason} before each. */
    public static void run(AbilityContext ctx, EndHandler[] handlers, byte reason,
                           DataKey endScaleKey, DataKey endReasonKey)
    {
        if (handlers == null || handlers.length == 0) return;

        for (EndHandler handler : handlers)
        {
            if (!handler.handles(reason)) continue;
            ctx.set(endScaleKey, handler.scaleFor(reason));
            ctx.set(endReasonKey, reason);
            handler.actions().run(ctx);
        }
    }
}
