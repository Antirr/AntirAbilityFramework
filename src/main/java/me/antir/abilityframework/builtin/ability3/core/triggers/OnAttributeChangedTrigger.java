package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;

/**
 * Activates whenever ONE watched caster attribute changes value — the plain-change sibling
 * of {@link OnAttributeThresholdTrigger} (no line to cross; every effective-value change
 * fires). One attribute per trigger; watch several by authoring several triggers side by
 * side. Driven by AntirAttributes' {@code AttributeChangedEvent}, so it is event-driven
 * and free while nothing changes. For keeping a persistent effect derived from attributes
 * in sync:
 *
 * <pre>"Triggers": [
 *   { "Type": "OnAttributeChanged", "Attribute": "CurseEnergyControl" },
 *   { "Type": "OnAttributeChanged", "Attribute": "Output", "Step": 5 }
 * ]</pre>
 *
 * On a move, the move casts itself; as a top-level trigger, the ability re-activates.
 * Attributes that change every tick (throttles, regen) will fire it just as often — point
 * such a move at cheap idempotent actions, or author {@code Step} to quantize firing: the
 * trigger then only fires when the value crosses a multiple of the step (Step 5 → at 5, 10,
 * 15, …, in either direction), swallowing every jitter inside a band.
 */
public class OnAttributeChangedTrigger extends EventTrigger<AttributeChange>
{
    public static final BuilderCodec<OnAttributeChangedTrigger> CODEC = BuilderCodec.builder(OnAttributeChangedTrigger.class, OnAttributeChangedTrigger::new, Trigger.ABSTRACT_CODEC)
        .append(new KeyedCodec<>("Attribute", Codec.STRING, true), (t, v) -> t.attributeId = v, t -> t.attributeId)
        .documentation("The caster attribute to watch (an EntityAttributeType id); any value change fires.")
        .add()
        .append(new KeyedCodec<>("Step", Codec.FLOAT), (t, v) -> t.step = v != null ? v : 0.0f, t -> t.step)
        .documentation("Quantizes firing: only fire when the value crosses a multiple of this step (5 -> at 5, 10, 15, ...). 0 (default) = every effective change.")
        .add()
        .build();

    private String attributeId;
    private float step;
    private int attribute = Integer.MIN_VALUE;

    @Override
    public TriggerFamily<AttributeChange> family() {
        return TriggerFamily.ON_ATTRIBUTE_CHANGED;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (attributeId == null)
        {
            ctx.error("OnAttributeChanged is missing its \"Attribute\"");
            return;
        }
        attribute = ctx.assetIndex(EntityAttributeType.getAssetMap(), "entity attribute", "Attribute", attributeId);
        if (step < 0.0f) ctx.error("Step must be >= 0 (got " + step + ")");
    }

    @Override
    public boolean matches(int level, AttributeChange info)
    {
        if (!watches(info.typeIndex())) return false;
        // Step-quantized: only a change that lands in a different step band fires (crossing a
        // multiple of the step in either direction); jitter inside a band is swallowed.
        return step <= 0.0f || Math.floor(info.oldValue() / step) != Math.floor(info.newValue() / step);
    }

    /** Whether the changed attribute (an {@code AttributeChangedEvent.typeIndex}) is watched. */
    public boolean watches(int typeIndex) {
        return attribute == typeIndex;
    }
}
