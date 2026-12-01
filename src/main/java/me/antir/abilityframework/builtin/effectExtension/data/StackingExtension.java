package me.antir.abilityframework.builtin.effectExtension.data;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

/**
 * Stack accumulation for an effect — the concept the engine has no notion of.
 *
 * <p>Hytale's effect model offers only {@code OverlapBehavior { Extend, Overwrite, Ignore }}: a
 * second application either lengthens the duration, replaces it, or is dropped. There is no stack
 * count, no amplifier, and {@code ActiveEntityEffect} has no field to hold one. So "three poison hits
 * before the poison takes" cannot be expressed at all without this.
 *
 * <p>Authored beside the effect, inline or as a standalone override:
 * <pre>
 * "Extensions": {
 *   "Stacking": { "MaxStacks": 6, "TriggerAt": 3, "DecayPerStackSeconds": 4.0 }
 * }
 * </pre>
 *
 * <p>Deliberately knows nothing about what a stack means or where it accumulates. Callers address
 * stacks with an opaque {@code slot} int (see {@code EffectStacks}), so one effect can accumulate
 * independent counts against as many sub-targets as the caller wants — a limb, a body zone, a
 * damage school — without this class or the framework learning about any of them.
 */
public final class StackingExtension implements IEffectExtension
{
    public static final BuilderCodec<StackingExtension> CODEC = BuilderCodec.builder(StackingExtension.class, StackingExtension::new)
        .append(new KeyedCodec<>("MaxStacks", Codec.INTEGER),
                (e, v) -> e.maxStacks = v != null ? Math.max(1, v) : e.maxStacks, e -> e.maxStacks)
        .documentation("Ceiling on accumulated stacks per slot (default 1). Further applications clamp.").add()
        .append(new KeyedCodec<>("TriggerAt", Codec.INTEGER),
                (e, v) -> e.triggerAt = v != null ? Math.max(1, v) : e.triggerAt, e -> e.triggerAt)
        .documentation("Stacks required before the effect actually applies (default 1 = applies on the first hit). "
                + "Below this the stacks accumulate silently.").add()
        .append(new KeyedCodec<>("DecayPerStackSeconds", Codec.FLOAT),
                (e, v) -> e.decayPerStackSeconds = v != null ? Math.max(0.0f, v) : e.decayPerStackSeconds, e -> e.decayPerStackSeconds)
        .documentation("Seconds of no new application before one stack falls off (0 = stacks never decay). "
                + "This is what makes a threshold mean 'three hits in quick succession' rather than 'three hits ever'.").add()
        .append(new KeyedCodec<>("RefreshOnApply", Codec.BOOLEAN),
                (e, v) -> e.refreshOnApply = v == null || v, e -> e.refreshOnApply)
        .documentation("Whether a new application resets the decay timer on the whole slot (default true).").add()
        .append(new KeyedCodec<>("AtMaxApply", Codec.STRING),
                (e, v) -> e.atMaxApply = v, e -> e.atMaxApply)
        .documentation("Entity effect applied to the carrier the moment a slot reaches MaxStacks — the escalation "
                + "a pure count cannot express (\"burnout long enough and it becomes an injury\"). Applied once per "
                + "arrival at the ceiling: further additions clamp and do not re-fire until the slot decays below it.").add()
        .build();

    public static final KeyedCodec<StackingExtension> KEYED_CODEC = new KeyedCodec<>("Stacking", CODEC);

    private int maxStacks = 1;
    private int triggerAt = 1;
    private float decayPerStackSeconds;
    private boolean refreshOnApply = true;
    private String atMaxApply;

    public int getMaxStacks() {
        return maxStacks;
    }

    public int getTriggerAt() {
        return triggerAt;
    }

    public float getDecayPerStackSeconds() {
        return decayPerStackSeconds;
    }

    public boolean isRefreshOnApply() {
        return refreshOnApply;
    }

    /** Effect id applied on reaching {@link #getMaxStacks()}, or {@code null} when nothing escalates. */
    public String getAtMaxApply() {
        return atMaxApply;
    }

    public boolean escalates() {
        return atMaxApply != null && !atMaxApply.isBlank();
    }

    /** Whether stacks fall off over time; false means a threshold counts hits over the whole session. */
    public boolean decays() {
        return decayPerStackSeconds > 0.0f;
    }
}
