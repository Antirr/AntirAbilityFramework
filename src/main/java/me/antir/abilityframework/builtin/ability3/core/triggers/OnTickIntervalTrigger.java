package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * The TICK door — its own trigger kind, not an {@link EventTrigger}: activates the
 * ability every N seconds while learned and enabled (regen pulses, auras). There is no
 * event to match; the pacing lives per ability id on AbilityCooldowns, driven by
 * {@code AbilitySystems.IntervalTriggerSystem}. It keeps a {@link #typeBit()} purely for
 * the per-entity bitmask fast-reject, so entities without an interval passive pay one
 * AND per tick.
 */
public class OnTickIntervalTrigger extends Trigger
{
    public static final BuilderCodec<OnTickIntervalTrigger> CODEC = BuilderCodec.builder(OnTickIntervalTrigger.class, OnTickIntervalTrigger::new, Trigger.ABSTRACT_CODEC)
        .append(new KeyedCodec<>("Seconds", ScaledFloat.CODEC, true), (t, v) -> t.seconds = v, t -> t.seconds).add()
        .build();

    private ScaledFloat seconds = ScaledFloat.of(5.0f);

    @Override
    public int typeBit() {
        return TriggerFamily.ON_TICK_INTERVAL.bit();
    }

    @Override
    public void link(LinkContext ctx)
    {
        seconds.resolve(ctx, "Seconds");
        seconds.validateRange(ctx, "Seconds", 0.05f, 3600.0f);
    }

    public int intervalTicks(int level, int tps) {
        return Math.max(1, Math.round(seconds.get(level) * tps));
    }
}
