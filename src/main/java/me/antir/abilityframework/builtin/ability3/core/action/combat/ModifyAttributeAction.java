package me.antir.abilityframework.builtin.ability3.core.action.combat;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.clamp.RangeBound;

/**
 * The ability → {@link AttributeService} bridge for pool-style attributes (e.g. {@code Output}). One
 * action, four ops:
 *
 * <ul>
 *   <li>{@code Adjust} — nudges the value by ±{@code Amount}, clamped to the attribute's
 *       {@link RangeBound}. <b>Refused while an overcharge override is active</b> — this is the
 *       "±5 % only when not overcharged" gate. {@code {"Type":"ModifyAttribute","Attribute":"Output","Op":"Adjust","Amount":5}}</li>
 *   <li>{@code Multiply} / {@code Add} — the TEMPORARY BUFF pair: a keyed multiplicative or additive
 *       modifier layered over the base, left in place until {@code Clear} removes that key. This is how a
 *       stance raises an attribute for its duration without touching the base value, so an interrupted
 *       teardown can never bake the buff in permanently.
 *       {@code {"Op":"Multiply","Attribute":"MeleeDamage","Amount":1.4,"Key":"blue_fists"}}
 *       Both REQUIRE a {@code Key} (link error otherwise) — an unkeyed buff would collide with every
 *       other buff on the attribute.</li>
 *   <li>{@code Overcharge} — writes a keyed VALUE-override modifier equal to {@code Amount}, the only
 *       path <em>above</em> max (asPercent then reads &gt;100 %). {@code {"Op":"Overcharge","Amount":130,"Key":"domain"}}</li>
 *   <li>{@code Capacity} — sets the max edge to {@code Amount} via {@code setBound} (discrete capacity
 *       upgrade; min is preserved). {@code {"Op":"Capacity","Amount":150}}</li>
 *   <li>{@code Clear} — removes the keyed modifier (drops an overcharge). {@code {"Op":"Clear","Key":"domain"}}</li>
 * </ul>
 *
 * <p>{@code "Target"} picks the subject ({@code Self} default, {@code Caster}, or the gathered
 * {@code Targets}). The mutation goes through {@link AttributeService} on {@code ctx.store}, so the
 * per-tick change event and network update ride along automatically.
 */
public class ModifyAttributeAction implements Action
{
    public enum Op
    {
        Adjust,
        Multiply,
        Add,
        Overcharge,
        Capacity,
        Clear;

        public static final EnumCodec<Op> CODEC = new EnumCodec<>(Op.class);
    }

    /** Default modifier key for Overcharge/Clear when none is authored. */
    private static final String DEFAULT_KEY = "overcharge";

    public static final BuilderCodec<ModifyAttributeAction> CODEC = BuilderCodec.builder(ModifyAttributeAction.class, ModifyAttributeAction::new)
        .append(new KeyedCodec<>("Attribute", Codec.STRING, true), (a, v) -> a.attributeId = v, a -> a.attributeId).add()
        .append(new KeyedCodec<>("Op", Op.CODEC), (a, v) -> a.op = v != null ? v : Op.Adjust, a -> a.op)
        .documentation("Adjust (default, gated ±clamped nudge), Multiply/Add (keyed temporary buff — needs a Key), "
            + "Overcharge (VALUE override past max), Capacity (set max via setBound), or Clear (remove keyed modifier).").add()
        .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC), (a, v) -> a.amount = v != null ? v : ScaledFloat.of(0.0f), a -> a.amount).add()
        .append(new KeyedCodec<>("Key", Codec.STRING), (a, v) -> a.key = v != null ? v : "", a -> a.key)
        .documentation("Modifier key. Required for Multiply/Add; Overcharge/Clear default to \"overcharge\".").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Self, a -> a.target).add()
        .build();

    private String attributeId;
    private transient int attribute = Integer.MIN_VALUE;
    private Op op = Op.Adjust;
    private ScaledFloat amount = ScaledFloat.of(0.0f);
    private String key = "";
    private Anchor target = Anchor.Self;

    public ModifyAttributeAction() {}

    @Override
    public void link(LinkContext ctx)
    {
        if (attributeId == null || attributeId.isEmpty())
        {
            ctx.error("ModifyAttribute is missing its \"Attribute\"");
            return;
        }
        attribute = EntityAttributeType.getIndex(attributeId);
        if (attribute < 0) ctx.error("ModifyAttribute references unknown attribute \"" + attributeId + "\"");
        amount.resolve(ctx, "Amount");
        // Keyed buffs have no safe default: two stances sharing the "overcharge" fallback would
        // silently overwrite each other's modifier, and whichever ended last would strip both.
        if ((op == Op.Multiply || op == Op.Add) && key.isEmpty())
            ctx.error("ModifyAttribute Op \"" + op + "\" needs a \"Key\" — it is what Op \"Clear\" removes later");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (attribute < 0) return;
        double value = ctx.scaled(amount);
        switch (target)
        {
            case Caster -> apply(ctx, ctx.caster, value);
            case Self -> apply(ctx, ctx.self, value);
            case Targets -> { for (int i = 0; i < ctx.targetCount; i++) apply(ctx, ctx.targets[i], value); }
        }
    }

    private void apply(AbilityContext ctx, Ref<EntityStore> entity, double value)
    {
        if (entity == null || !entity.isValid()) return;
        switch (op)
        {
            case Adjust ->
            {
                // The overcharge override is the sole authority while present — refuse ±steps.
                if (AttributeService.hasValueOverride(entity, ctx.commandBuffer, attribute)) return;
                double target = AttributeService.getBase(entity, ctx.commandBuffer, attribute) + value;
                RangeBound rb = AttributeService.getBound(entity, ctx.commandBuffer, attribute, RangeBound.class);
                if (rb != null) target = Math.max(rb.getMin(), Math.min(rb.getMax(), target));
                AttributeService.setBase(entity, ctx.commandBuffer, attribute, target);
            }
            case Overcharge -> AttributeService.putModifier(entity, ctx.commandBuffer, attribute,
                    key.isEmpty() ? DEFAULT_KEY : key, AttributeModifier.override(value));
            case Capacity ->
            {
                RangeBound rb = AttributeService.getBound(entity, ctx.commandBuffer, attribute, RangeBound.class);
                double min = rb != null ? rb.getMin() : 0.0;
                AttributeService.setBound(entity, ctx.commandBuffer, attribute, new RangeBound(min, value));
            }
            case Multiply -> AttributeService.putMultiplicativeModifier(entity, ctx.commandBuffer, attribute, key, value);
            case Add -> AttributeService.putAdditiveModifier(entity, ctx.commandBuffer, attribute, key, value);
            case Clear -> AttributeService.removeModifier(entity, ctx.commandBuffer, attribute,
                    key.isEmpty() ? DEFAULT_KEY : key);
        }
    }
}
