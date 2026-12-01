package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Opt-in press buffering (cast-lifecycle-refactor step 7):
 *
 * <pre>{ "Buffer": { "Seconds": 0.3 } }</pre>
 *
 * <p>A press rejected because its lane is busy is HELD for this long instead of dropped, and
 * fires the moment the blocker ends. Absent — the default — means the press is dropped, which is
 * what every move did before and still does unless it asks otherwise.
 *
 * <p>This replaces a global 0.5s window that nothing could reach: buffering used to hang off a
 * {@code QUEUE} verdict from the lane matrix, and no cell in the codebase ever produced one, so
 * the whole subsystem was unreachable outside a debug command. Making it a property of the
 * incoming PRESS is what the feature was always for — with 25 authored {@code Recovery} values,
 * "don't drop my input during the recovery of the last one" is the feel it buys, and how long is
 * a per-move judgement, not a global constant.
 */
public class BufferDef
{
    public static final BuilderCodec<BufferDef> CODEC = BuilderCodec.builder(BufferDef.class, BufferDef::new)
        .append(new KeyedCodec<>("Seconds", ScaledFloat.CODEC, true), (d, v) -> d.seconds = v, d -> d.seconds)
        .documentation("How long a rejected press waits for its blocker to end before being dropped.").add()
        .build();

    private ScaledFloat seconds = ScaledFloat.of(0.0f);

    public BufferDef() {}

    public BufferDef(float seconds)
    {
        this.seconds = ScaledFloat.of(seconds);
    }

    public ScaledFloat seconds() {
        return seconds;
    }

    public void link(LinkContext ctx, String field)
    {
        seconds.resolve(ctx, field + ".Seconds");
        // An upper bound because this is INPUT FEEL, not a queue: a press held for seconds would
        // fire long after the player stopped expecting it, which reads as the game acting on its own.
        seconds.validateRange(ctx, field + ".Seconds", 0.0f, 2.0f);
    }
}
