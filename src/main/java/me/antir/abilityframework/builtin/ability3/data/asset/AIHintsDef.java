package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Per-ability AI legibility (design doc 7.1): decisions live in the brain, this block
 * just tells it what the ability is for. Compiled like everything else; read through
 * the AbilityAdvisor.
 *
 * <p>{@code DontUseWhen} is a list of GUARD ACTIONS (each must be side-effect-free) the
 * advisor PROBES individually: any guard that PASSES marks the ability "don't use here"
 * — e.g. a {@code Stat} guard matching when the target is already low.
 *
 * <pre>"AIHints": { "Role": "Nuke", "PreferredRange": 12, "Score": "10 + level",
 *   "DontUseWhen": [ { "Type": "Stat", ... } ] }</pre>
 */
public class AIHintsDef
{
    public static final BuilderCodec<AIHintsDef> CODEC = BuilderCodec.builder(AIHintsDef.class, AIHintsDef::new)
        .append(new KeyedCodec<>("Role", Codec.STRING), (d, v) -> d.role = v, d -> d.role)
        .add()
        .<Float>append(new KeyedCodec<>("PreferredRange", Codec.FLOAT), (d, v) -> d.preferredRange = v, d -> d.preferredRange)
        .add()
        .append(new KeyedCodec<>("Score", ScaledFloat.CODEC), (d, v) -> d.score = v, d -> d.score)
        .add()
        .append(new KeyedCodec<>("RequiresLOS", Codec.BOOLEAN), (d, v) -> d.requiresLos = v, d -> d.requiresLos)
        .add()
        .<Float>append(new KeyedCodec<>("TelegraphSeconds", Codec.FLOAT), (d, v) -> d.telegraphSeconds = v, d -> d.telegraphSeconds)
        .add()
        .append(new KeyedCodec<>("DontUseWhen", ActionList.CODEC), (d, v) -> d.dontUseWhen = v, d -> d.dontUseWhen)
        .add()
        .build();

    private String role = "";
    private float preferredRange = 8.0f;
    private ScaledFloat score = ScaledFloat.of(1.0f);
    private boolean requiresLos;
    private float telegraphSeconds;
    private ActionList dontUseWhen = ActionList.EMPTY;

    public void link(LinkContext ctx)
    {
        ctx.push("AIHints");
        score.resolve(ctx, "Score");
        dontUseWhen.link(ctx, "DontUseWhen");
        for (int i = 0; i < dontUseWhen.actions().length; i++)
        {
            if (!dontUseWhen.actions()[i].sideEffectFree())
                ctx.error("DontUseWhen[" + i + "]: the AI probes these — each entry must be a "
                    + "side-effect-free guard action");
        }
        ctx.pop();
    }

    public String role() {
        return role;
    }

    public float preferredRange() {
        return preferredRange;
    }

    public ScaledFloat score() {
        return score;
    }

    public boolean requiresLos() {
        return requiresLos;
    }

    public float telegraphSeconds() {
        return telegraphSeconds;
    }

    public ActionList dontUseWhen() {
        return dontUseWhen;
    }
}
