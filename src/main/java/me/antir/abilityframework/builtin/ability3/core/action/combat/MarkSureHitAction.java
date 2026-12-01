package me.antir.abilityframework.builtin.ability3.core.action.combat;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import me.antir.abilityframework.builtin.ability3.component.Marker.DamageAmpMark;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

/**
 * Marks every gathered target: the caster's next {@code Charges} hits on them are
 * guaranteed-amplified (design doc docs/domain-barrier-design.md §3/§8 — the
 * 0.2-second domain's one-hit sure-hit). Re-marking refreshes.
 */
public class MarkSureHitAction implements Action
{
    public static final BuilderCodec<MarkSureHitAction> CODEC = BuilderCodec.builder(MarkSureHitAction.class, MarkSureHitAction::new)
        .append(new KeyedCodec<>("Charges", ScaledFloat.CODEC), (a, v) -> a.charges = v, a -> a.charges).add()
        .append(new KeyedCodec<>("DurationSeconds", ScaledFloat.CODEC), (a, v) -> a.durationSeconds = v, a -> a.durationSeconds).add()
        .append(new KeyedCodec<>("Multiplier", ScaledFloat.CODEC), (a, v) -> a.multiplier = v, a -> a.multiplier).add()
        .append(new KeyedCodec<>("FlatBonus", ScaledFloat.CODEC), (a, v) -> a.flatBonus = v, a -> a.flatBonus).add()
        .build();

    private ScaledFloat charges = ScaledFloat.of(1);
    private ScaledFloat durationSeconds = ScaledFloat.of(8.0f);
    private ScaledFloat multiplier = ScaledFloat.of(1.5f);
    private ScaledFloat flatBonus = ScaledFloat.of(0.0f);

    @Override
    public void link(LinkContext ctx)
    {
        charges.resolve(ctx, "Charges");
        durationSeconds.resolve(ctx, "DurationSeconds");
        multiplier.resolve(ctx, "Multiplier");
        flatBonus.resolve(ctx, "FlatBonus");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        UUIDComponent casterUuid = ctx.commandBuffer.getComponent(ctx.caster, UUIDComponent.getComponentType());
        if (casterUuid == null) return;

        long expiry = ctx.tick() + ctx.secondsToTicks(ctx.scaled(durationSeconds));
        for (int i = 0; i < ctx.targetCount; i++)
        {
            if (AbilityContext.sameEntity(ctx.targets[i], ctx.caster)) continue;
            DamageAmpMark mark = ctx.ensureComponent(ctx.targets[i], DamageAmpMark.getComponentType());
            mark.markerUuid = casterUuid.getUuid();
            mark.charges = Math.max(1, (int) Math.round(charges.value(ctx)));
            mark.expiryTick = expiry;
            mark.multiplier = ctx.scaled(multiplier);
            mark.flatBonus = ctx.scaled(flatBonus);
        }
    }
}
