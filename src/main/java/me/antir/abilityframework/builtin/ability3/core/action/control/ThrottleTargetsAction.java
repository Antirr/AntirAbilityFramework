package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Per-target re-apply gate for periodic lists (OnTick, WhileInside, sure-hit pulses):
 * drops targets that passed this throttle less than {@code Seconds} ago and stamps the
 * ones let through, keyed on the target's AbilityData — so a channel doesn't restack its
 * effect every pulse. Distinct throttles in one ability need distinct Keys.
 *
 * <pre>{ "Type": "ThrottleTargets", "Key": "shrine_bleed", "Seconds": 2 },
 * { "Type": "ApplyEffect", ... }</pre>
 */
public class ThrottleTargetsAction implements Action
{
    public static final BuilderCodec<ThrottleTargetsAction> CODEC = BuilderCodec.builder(ThrottleTargetsAction.class, ThrottleTargetsAction::new)
        .append(new KeyedCodec<>("Key", Codec.STRING, true), (a, v) -> a.key = v, a -> a.key)
        .documentation("AbilityData key holding the next-allowed tick; unique per throttle site.").add()
        .append(new KeyedCodec<>("Seconds", ScaledFloat.CODEC), (a, v) -> a.seconds = v, a -> a.seconds)
        .documentation("Minimum time between passes per target.").add()
        .build();

    private String key = "";
    private int keyIndex = -1;
    private ScaledFloat seconds = ScaledFloat.of(1.0f);

    @Override
    public void link(LinkContext ctx)
    {
        seconds.resolve(ctx, "Seconds");
        seconds.validateRange(ctx, "Seconds", 0.0f, 3600.0f);
        if (!key.isEmpty()) keyIndex = DataKeys.intern(key);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.targetCount == 0) return;
        long now = ctx.tick();
        long interval = Math.max(1, ctx.secondsToTicks(ctx.scaled(seconds)));
        int write = 0;
        for (int i = 0; i < ctx.targetCount; i++)
        {
            Ref<EntityStore> target = ctx.targets[i];
            AbilityData data = ctx.commandBuffer.getComponent(target, AbilityData.getComponentType());
            if (data != null && data.getNumber(keyIndex, 0.0) > now) continue; // still cooling down — drop
            if (data == null) data = ctx.ensureComponent(target, AbilityData.getComponentType());
            data.setNumber(keyIndex, (double) (now + interval));
            if (write != i)
            {
                ctx.targets[write] = target;
                ctx.hitLocations[write].set(ctx.hitLocations[i]);
                ctx.hasHitLocation[write] = ctx.hasHitLocation[i];
            }
            write++;
        }
        ctx.targetCount = write;
    }
}
