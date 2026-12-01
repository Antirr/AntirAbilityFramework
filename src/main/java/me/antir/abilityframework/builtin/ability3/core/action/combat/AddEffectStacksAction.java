package me.antir.abilityframework.builtin.ability3.core.action.combat;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.effectExtension.api.EffectStacks;

/**
 * Accumulates stacks of an entity effect on the {@code Target} anchor, applying the effect itself once
 * the effect's authored {@code TriggerAt} threshold is reached.
 *
 * <p>The stacking machinery ({@code StackingExtension}, {@code EffectStacks}) had no JSON-facing verb:
 * only code could put a stack on something. This is that verb, so an ability can express "channelling
 * this wears you down" or "three hits and it sets in" without a bespoke system per effect.
 *
 * <pre>{ "Type": "AddEffectStacks", "Effect": "Rct_Burnout", "Count": 2, "Target": "Caster" }</pre>
 *
 * <p>{@code Count} is a {@link ScaledFloat}, so accrual can scale with ability level or any authored
 * expression — which is what lets one call site charge different rates for different work.
 *
 * <p>Everything else (ceiling, decay rate, threshold, the {@code AtMaxApply} escalation) lives on the
 * effect asset, not here: two abilities that stack the same effect must not be able to disagree about
 * how it decays.
 */
public class AddEffectStacksAction implements Action
{
    public static final BuilderCodec<AddEffectStacksAction> CODEC = BuilderCodec.builder(AddEffectStacksAction.class, AddEffectStacksAction::new)
        .append(new KeyedCodec<>("Effect", Codec.STRING, true), (a, v) -> a.effectId = v, a -> a.effectId)
        .documentation("Entity effect whose stacks accumulate. Its \"Stacking\" extension supplies MaxStacks, TriggerAt, decay and AtMaxApply.").add()
        .append(new KeyedCodec<>("Count", ScaledFloat.CODEC), (a, v) -> a.count = v, a -> a.count)
        .documentation("Stacks added per execution (default 1); rounded to the nearest whole stack. Scale it to charge heavier work more.").add()
        .append(new KeyedCodec<>("Slot", Codec.INTEGER), (a, v) -> a.slot = v != null ? v : 0, a -> a.slot)
        .documentation("Opaque sub-target id keeping independent counts under one effect (a limb, a school). Default 0 = one count per entity.").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Targets, a -> a.target)
        .documentation("Who accumulates: Targets (default, the gathered buffer), Caster, or Self.").add()
        .append(new KeyedCodec<>("ApplyOnTrigger", Codec.BOOLEAN), (a, v) -> a.applyOnTrigger = v == null || v, a -> a.applyOnTrigger)
        .documentation("Whether reaching TriggerAt applies the effect itself (default true). False accumulates silently — for effects whose stacks are read directly rather than felt as a status.").add()
        .build();

    // Interned in link, not construction: asset maps may not be populated when code abilities build.
    private String effectId;
    private int effect = Integer.MIN_VALUE;
    private ScaledFloat count;
    private int slot;
    private Anchor target = Anchor.Targets;
    private boolean applyOnTrigger = true;

    public AddEffectStacksAction() {}

    @Override
    public void link(LinkContext ctx)
    {
        if (effectId == null)
        {
            ctx.error("AddEffectStacks is missing its \"Effect\"");
            return;
        }
        effect = ctx.assetIndex(EntityEffect.getAssetMap(), "entity effect", "Effect", effectId);
        if (count != null)
        {
            count.resolve(ctx, "Count");
            count.validateRange(ctx, "Count", 0.0f, Float.MAX_VALUE);
        }
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (effect == Integer.MIN_VALUE || effect < 0) return;

        int stacks = count != null ? Math.round(ctx.scaled(count)) : 1;
        if (stacks <= 0) return;

        switch (target)
        {
            case Caster -> add(ctx, ctx.caster, stacks);
            case Self -> add(ctx, ctx.self, stacks);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                    add(ctx, ctx.targets[i], stacks);
            }
        }
    }

    private void add(AbilityContext ctx, Ref<EntityStore> entity, int stacks)
    {
        if (entity == null || !entity.isValid()) return;

        boolean triggered = EffectStacks.addAndCheckTrigger(entity, ctx.store, ctx.commandBuffer, effect, slot, stacks);
        if (triggered && applyOnTrigger)
        {
            EffectStacks.applyEffect(entity, ctx.commandBuffer, effectId);
        }
    }
}
