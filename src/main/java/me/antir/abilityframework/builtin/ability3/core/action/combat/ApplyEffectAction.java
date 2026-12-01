package me.antir.abilityframework.builtin.ability3.core.action.combat;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.effectExtension.api.EntityEffects;

/**
 * Applies an entity effect asset to the {@code Target} anchor — the gathered target
 * buffer by default, or {@code Caster}/{@code Self} directly (a skill rooting its own
 * caster mid-choreography needs no ForEachTarget) — optionally with a scaled duration.
 */
public class ApplyEffectAction implements Action
{
    public static final BuilderCodec<ApplyEffectAction> CODEC = BuilderCodec.builder(ApplyEffectAction.class, ApplyEffectAction::new)
        .append(new KeyedCodec<>("Effect", Codec.STRING, true), (a, v) -> a.effectId = v, a -> a.effectId).add()
        .append(new KeyedCodec<>("DurationSeconds", ScaledFloat.CODEC), (a, v) -> a.duration = v, a -> a.duration)
        .documentation("Overrides the effect asset's own duration when present.").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Targets, a -> a.target)
        .documentation("Who to affect: Targets (default, the gathered buffer), Caster, or Self.").add()
        .build();

    // The authored id (JSON or code); interned to the index in link — asset maps may not
    // be populated when code abilities construct, so construction never interns.
    private String effectId;
    private int effect = Integer.MIN_VALUE;
    private ScaledFloat duration;
    private Anchor target = Anchor.Targets;

    public ApplyEffectAction() {}

    public ApplyEffectAction(String effectId, ScaledFloat duration)
    {
        this.effectId = effectId;
        this.duration = duration;
    }

    public ApplyEffectAction target(Anchor target) { this.target = target != null ? target : Anchor.Targets; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (effectId == null)
        {
            ctx.error("ApplyEffect is missing its \"Effect\"");
            return;
        }
        effect = ctx.assetIndex(EntityEffect.getAssetMap(), "entity effect", "Effect", effectId);
        if (duration != null)
        {
            duration.resolve(ctx, "DurationSeconds");
            duration.validateRange(ctx, "DurationSeconds", 0.0f, Float.MAX_VALUE);
        }
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        EntityEffect asset = EntityEffect.getAssetMap().getAsset(effect);
        if (asset == null) return;

        switch (target)
        {
            case Caster -> apply(ctx, asset, ctx.caster);
            case Self -> apply(ctx, asset, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                    apply(ctx, asset, ctx.targets[i]);
            }
        }
    }

    private void apply(AbilityContext ctx, EntityEffect asset, Ref<EntityStore> entity)
    {
        if (entity == null || !entity.isValid()) return;
        // Queued, not immediate — see EntityEffects. An action list can be reached from a damage
        // handler, and the engine holds an iterator over the effect map while dispatching effect DoT.
        if (duration != null) EntityEffects.apply(entity, ctx.commandBuffer, effect, asset, ctx.scaled(duration), asset.getOverlapBehavior());
        else EntityEffects.apply(entity, ctx.commandBuffer, asset);
    }
}
