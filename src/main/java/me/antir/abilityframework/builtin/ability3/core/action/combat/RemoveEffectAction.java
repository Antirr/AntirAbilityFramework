package me.antir.abilityframework.builtin.ability3.core.action.combat;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.effectExtension.api.EntityEffects;

/**
 * Removes an entity effect from the {@code Target} anchor — the gathered target buffer by
 * default, or {@code Caster}/{@code Self} directly (mirrors {@link ApplyEffectAction} so an
 * escape art can strip a root off its own caster without a ForEachTarget). Toggle-off /
 * cleanup verb.
 */
public class RemoveEffectAction implements Action
{
    public static final BuilderCodec<RemoveEffectAction> CODEC = BuilderCodec.builder(RemoveEffectAction.class, RemoveEffectAction::new)
        .append(new KeyedCodec<>("Effect", com.hypixel.hytale.codec.Codec.STRING, true), (a, v) -> a.effectId = v, a -> a.effectId).add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Targets, a -> a.target)
        .documentation("Who to clear: Targets (default, the gathered buffer), Caster, or Self.").add()
        .build();

    // The authored id (JSON or code); interned to the index in link.
    private String effectId;
    private int effect = Integer.MIN_VALUE;
    private Anchor target = Anchor.Targets;

    public RemoveEffectAction() {}

    public RemoveEffectAction(String effectId)
    {
        this.effectId = effectId;
    }

    public RemoveEffectAction target(Anchor target) { this.target = target != null ? target : Anchor.Targets; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (effectId == null) ctx.error("RemoveEffect is missing its \"Effect\"");
        else effect = ctx.assetIndex(EntityEffect.getAssetMap(), "entity effect", "Effect", effectId);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target)
        {
            case Caster -> remove(ctx, ctx.caster);
            case Self -> remove(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++) remove(ctx, ctx.targets[i]);
            }
        }
    }

    private void remove(AbilityContext ctx, Ref<EntityStore> entity)
    {
        if (entity == null || !entity.isValid()) return;
        // Queued, not immediate — see EntityEffects. A channel's OnEnd runs wherever the interrupt
        // came from, and damage-over-time interrupts arrive with the engine mid-iteration over the
        // very map this would edit.
        EntityEffects.remove(entity, ctx.commandBuffer, effect);
    }
}
