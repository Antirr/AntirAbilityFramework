package me.antir.abilityframework.builtin.attributes.interactions;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.clamp.RangeBound;

/**
 * The native-interaction face of {@link AttributeService} — mutate an attribute of the interacting
 * entity straight from item/block interaction JSON:
 *
 * <pre>
 * "Interactions": { "Use": { "Interactions": [
 *   { "Type": "ModifyAttribute", "Attribute": "Vitality", "Op": "AdjustBase", "Amount": 5 },
 *   { "Type": "ModifyAttribute", "Attribute": "Output", "Op": "SetBounds", "Max": 150 } ] } }
 * </pre>
 *
 * Ops: {@code PutAdditive}/{@code PutMultiplicative}/{@code PutOverride} write a keyed persistent
 * modifier ({@code Key}, default {@code "interaction"}); {@code RemoveModifier} removes that key;
 * {@code ClearModifiers} drops them all; {@code SetBase}/{@code AdjustBase} write the base;
 * {@code SetCurrent}/{@code AdjustCurrent} mutate a pool's current value; {@code SetBounds}
 * overwrites the {@link RangeBound} edges given by {@code Min}/{@code Max} (an omitted edge keeps
 * the existing one, or 0); {@code ClearBound} removes the bound.
 *
 * <p>Always applies to the interacting entity (there is no ability-context Caster/Targets here).
 * The attribute index is resolved per run — interactions are decoded once and never relinked, so a
 * cached index would go stale across attribute-asset reloads. Fails only on an unknown attribute id.
 */
public class ModifyAttributeInteraction extends SimpleInstantInteraction
{
    public enum Op
    {
        PutAdditive,
        PutMultiplicative,
        PutOverride,
        RemoveModifier,
        ClearModifiers,
        SetBase,
        AdjustBase,
        SetCurrent,
        AdjustCurrent,
        SetBounds,
        ClearBound;

        public static final EnumCodec<Op> CODEC = new EnumCodec<>(Op.class);
    }

    /** Default modifier key when none is authored. */
    private static final String DEFAULT_KEY = "interaction";

    public static final BuilderCodec<ModifyAttributeInteraction> CODEC = BuilderCodec.builder(
            ModifyAttributeInteraction.class, ModifyAttributeInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Attribute", Codec.STRING, true), (i, v) -> i.attributeId = v, i -> i.attributeId).add()
        .append(new KeyedCodec<>("Op", Op.CODEC), (i, v) -> i.op = v != null ? v : Op.AdjustBase, i -> i.op)
        .documentation("PutAdditive/PutMultiplicative/PutOverride (keyed modifier), RemoveModifier, ClearModifiers, SetBase, AdjustBase (default), SetCurrent, AdjustCurrent, SetBounds (Min/Max), ClearBound.").add()
        .<Double>append(new KeyedCodec<>("Amount", Codec.DOUBLE), (i, v) -> i.amount = v != null ? v : 0.0, i -> i.amount).add()
        .append(new KeyedCodec<>("Key", Codec.STRING), (i, v) -> i.key = v != null ? v : "", i -> i.key)
        .documentation("Modifier key for the Put*/RemoveModifier ops (default \"interaction\").").add()
        .<Double>append(new KeyedCodec<>("Min", Codec.DOUBLE), (i, v) -> i.min = v, i -> i.min)
        .documentation("SetBounds only: new lower edge (omit to keep the existing one).").add()
        .<Double>append(new KeyedCodec<>("Max", Codec.DOUBLE), (i, v) -> i.max = v, i -> i.max)
        .documentation("SetBounds only: new upper edge (omit to keep the existing one).").add()
        .build();

    private String attributeId = "";
    private Op op = Op.AdjustBase;
    private double amount;
    private String key = "";
    private Double min;
    private Double max;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || !entity.isValid() || commandBuffer == null) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        int attribute = EntityAttributeType.getIndex(attributeId);
        if (attribute < 0) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        Store<EntityStore> store = commandBuffer.getStore();
        switch (op)
        {
            case PutAdditive -> AttributeService.putAdditiveModifier(entity, commandBuffer, attribute, key(), amount);
            case PutMultiplicative -> AttributeService.putMultiplicativeModifier(entity, commandBuffer, attribute, key(), amount);
            case PutOverride -> AttributeService.putOverrideModifier(entity, commandBuffer, attribute, key(), amount);
            case RemoveModifier -> AttributeService.removeModifier(entity, commandBuffer, attribute, key());
            case ClearModifiers -> AttributeService.clearModifiers(entity, commandBuffer, attribute);
            case SetBase -> AttributeService.setBase(entity, commandBuffer, attribute, amount);
            case AdjustBase -> AttributeService.adjustBase(entity, commandBuffer, attribute, amount);
            case SetCurrent -> AttributeService.setCurrent(entity, commandBuffer, attribute, amount);
            case AdjustCurrent -> AttributeService.adjustCurrent(entity, commandBuffer, attribute, amount);
            case SetBounds ->
            {
                RangeBound rb = AttributeService.getBound(entity, commandBuffer, attribute, RangeBound.class);
                double lo = min != null ? min : rb != null ? rb.getMin() : 0.0;
                double hi = max != null ? max : rb != null ? rb.getMax() : 0.0;
                AttributeService.setBound(entity, commandBuffer, attribute, new RangeBound(lo, hi));
            }
            case ClearBound -> AttributeService.clearBound(entity, commandBuffer, attribute);
        }
    }

    private String key()
    {
        return key.isEmpty() ? DEFAULT_KEY : key;
    }
}
