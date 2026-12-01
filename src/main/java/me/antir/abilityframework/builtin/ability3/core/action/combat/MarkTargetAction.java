package me.antir.abilityframework.builtin.ability3.core.action.combat;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import me.antir.abilityframework.builtin.ability3.component.Marker.BasicMarker;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

/**
 * Designates every gathered target with a plain ({@link BasicMarker}) marker from
 * the caster: their seeking constructs (homing projectiles with {@code RequireMark}) will
 * lock onto these and nothing else. Re-marking refreshes the expiry. Generic and reusable;
 * a domain's percentage-weighted sure-hit uses {@code MarkSureHitTargets} instead.
 *
 * <pre>{ "Type": "MarkTarget", "DurationSeconds": 6 }</pre>
 */
public class MarkTargetAction implements Action
{
    public static final BuilderCodec<MarkTargetAction> CODEC = BuilderCodec.builder(MarkTargetAction.class, MarkTargetAction::new)
        .append(new KeyedCodec<>("DurationSeconds", ScaledFloat.CODEC), (a, v) -> a.durationSeconds = v, a -> a.durationSeconds)
        .documentation("How long the designation lasts; 0 = until cleared/death.").add()
        .build();

    private ScaledFloat durationSeconds = ScaledFloat.of(6.0f);

    @Override
    public void link(LinkContext ctx)
    {
        durationSeconds.resolve(ctx, "DurationSeconds");
        durationSeconds.validateRange(ctx, "DurationSeconds", 0.0f, Float.MAX_VALUE);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        UUIDComponent casterUuid = ctx.commandBuffer.getComponent(ctx.caster, UUIDComponent.getComponentType());
        if (casterUuid == null) return;

        float duration = ctx.scaled(durationSeconds);
        long expiry = duration > 0.0f ? ctx.tick() + ctx.secondsToTicks(duration) : 0L;
        for (int i = 0; i < ctx.targetCount; i++)
        {
            if (AbilityContext.sameEntity(ctx.targets[i], ctx.caster)) continue;
            BasicMarker marker = ctx.ensureComponent(ctx.targets[i], BasicMarker.genericType());
            marker.markerUuid = casterUuid.getUuid();
            marker.expiryTick = expiry;
        }
    }
}
