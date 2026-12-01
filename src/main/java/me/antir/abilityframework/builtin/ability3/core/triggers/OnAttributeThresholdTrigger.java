package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;

/**
 * The AntirAttributes mirror of {@link OnStatThresholdTrigger}: activates when a caster
 * ATTRIBUTE (an {@link EntityAttributeType}) crosses a threshold. Edge-triggered like its
 * stat sibling, but driven by AntirAttributes' own {@code AttributeChangedEvent} rather
 * than a poll — the event's old→new pair IS the crossing, so no per-slot edge state is
 * kept and a below-threshold spawn (which fires no change event) never mis-triggers.
 * Exactly one direction per trigger:
 *
 * <pre>
 * {"Type":"OnAttributeThreshold","Attribute":"CursedEnergy","Below":0.2,"Unit":"Percent"}
 * {"Type":"OnAttributeThreshold","Attribute":"Poise","Below":10}
 * {"Type":"OnAttributeThreshold","Attribute":"Rage","AtLeast":100}
 * </pre>
 *
 * <p>Percent needs the attribute to carry a bounded max (a RangeBound); an unbounded
 * attribute has no meaningful max, so a Percent threshold on it never fires.
 */
public class OnAttributeThresholdTrigger extends EventTrigger<AttributeChange>
{
    public static final BuilderCodec<OnAttributeThresholdTrigger> CODEC = BuilderCodec.builder(OnAttributeThresholdTrigger.class, OnAttributeThresholdTrigger::new, Trigger.ABSTRACT_CODEC)
        .append(new KeyedCodec<>("Attribute", com.hypixel.hytale.codec.Codec.STRING, true), (t, v) -> t.attributeId = v, t -> t.attributeId)
        .documentation("The caster attribute to watch (an EntityAttributeType id).").add()
        .append(new KeyedCodec<>("Below", ScaledFloat.CODEC), (t, v) -> t.below = v, t -> t.below)
        .documentation("Fires when the value drops UNDER this. Absolute, or a [0,1] fraction when Unit=Percent.").add()
        .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (t, v) -> t.atLeast = v, t -> t.atLeast)
        .documentation("Fires when the value rises to/over this. Absolute, or a [0,1] fraction when Unit=Percent.").add()
        .append(new KeyedCodec<>("Unit", ThresholdUnit.CODEC), (t, v) -> t.unit = v, t -> t.unit)
        .documentation("Absolute (default) reads the raw attribute value; Percent reads value/max in [0,1].").add()
        .build();

    private String attributeId;
    private int attribute = Integer.MIN_VALUE;
    private ScaledFloat below;
    private ScaledFloat atLeast;
    private ThresholdUnit unit = ThresholdUnit.ABSOLUTE;

    @Override
    public TriggerFamily<AttributeChange> family() {
        return TriggerFamily.ON_ATTRIBUTE_THRESHOLD;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (attributeId == null)
        {
            ctx.error("OnAttributeThreshold is missing its \"Attribute\"");
            return;
        }
        attribute = ctx.assetIndex(EntityAttributeType.getAssetMap(), "entity attribute", "Attribute", attributeId);
        if (below != null) below.resolve(ctx, "Below");
        if (atLeast != null) atLeast.resolve(ctx, "AtLeast");
        if ((below == null) == (atLeast == null))
            ctx.error("OnAttributeThreshold needs exactly one of \"Below\" or \"AtLeast\" (one crossing direction per trigger)");
    }

    @Override
    public boolean matches(int level, AttributeChange info)
    {
        return info.typeIndex() == attribute
                && crossed(level, info.oldValue(), info.newValue(), info.boundMax());
    }

    /** The resolved attribute type index (matches {@code AttributeChangedEvent.typeIndex}). */
    public int attributeIndex() {
        return attribute;
    }

    /** True when the bound needs reading (Percent) — lets the poller skip the max lookup otherwise. */
    public boolean isPercent() {
        return unit == ThresholdUnit.PERCENT;
    }

    /**
     * Whether an attribute change from {@code oldValue} to {@code newValue} CROSSED this
     * trigger's line (the edge). {@code max} is the effective max used for Percent (ignored
     * for Absolute); a non-positive max makes a Percent trigger inert.
     */
    public boolean crossed(int level, double oldValue, double newValue, double max)
    {
        double from, to;
        if (unit == ThresholdUnit.PERCENT)
        {
            if (max <= 0.0) return false;
            from = oldValue / max;
            to = newValue / max;
        }
        else
        {
            from = oldValue;
            to = newValue;
        }
        if (below != null)
        {
            float t = below.get(level);
            return from >= t && to < t;
        }
        float t = atLeast.get(level);
        return from < t && to >= t;
    }
}
