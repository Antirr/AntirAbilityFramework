package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Activates when the owner receives an ability SIGNAL with the matching id — the listening
 * half of the {@code FireSignal} action. The id is a free-form contract between emitter and
 * listener (verbatim, case-sensitive); the signal's numeric data is already in the owner's
 * {@code AbilityData} when the reacting cast runs, readable via FetchValue/&#64;Param, and
 * the emitting entity seeds the target buffer:
 *
 * <pre>{ "Type": "OnSignal", "Id": "PackHunt" }</pre>
 *
 * On a move, the move casts itself; as a top-level trigger, the ability re-activates. The
 * emitting ability itself never reacts to its own signal (loop guard in the dispatch).
 */
public class OnSignalTrigger extends EventTrigger<OnSignalTrigger.Signal>
{
    /** The fired payload: the emitted id + its named numeric data. */
    public record Signal(String id, java.util.Map<String, Double> data) {}

    public static final BuilderCodec<OnSignalTrigger> CODEC = BuilderCodec.builder(OnSignalTrigger.class, OnSignalTrigger::new, Trigger.ABSTRACT_CODEC)
        .append(new KeyedCodec<>("Id", Codec.STRING, true), (t, v) -> t.id = v, t -> t.id)
        .documentation("The signal id to listen for (matches FireSignal's Id verbatim, case-sensitive).")
        .add()
        .build();

    private String id;

    @Override
    public TriggerFamily<OnSignalTrigger.Signal> family() {
        return TriggerFamily.ON_SIGNAL;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (id == null || id.isBlank()) ctx.error("OnSignal is missing its \"Id\"");
    }

    @Override
    public boolean matches(int level, Signal signal) {
        return signal.id().equals(id);
    }
}
