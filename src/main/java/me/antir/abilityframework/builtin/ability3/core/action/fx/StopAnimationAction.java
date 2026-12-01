package me.antir.abilityframework.builtin.ability3.core.action.fx;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Stops the animation playing in {@code Slot} on the {@code Target} anchor — the
 * counterpart to {@link PlayAnimationAction} (which normally auto-clears on its own;
 * use this for early cancellation or for clips played with {@code ClearOnFinish: false}).
 *
 * <p>JSON: {@code {"Type": "StopAnimation", "Slot": "Action", "SendToSelf": true}}
 */
public class StopAnimationAction implements Action
{
    public static final BuilderCodec<StopAnimationAction> CODEC = BuilderCodec.builder(StopAnimationAction.class, StopAnimationAction::new)
        .append(new KeyedCodec<>("Slot", new EnumCodec<>(AnimationSlot.class, EnumCodec.EnumStyle.CAMEL_CASE)), (a, v) -> a.slot = v != null ? v : AnimationSlot.Action, a -> a.slot).add()
        .append(new KeyedCodec<>("SendToSelf", Codec.BOOLEAN), (a, v) -> a.sendToSelf = v != null && v, a -> a.sendToSelf).add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Caster, a -> a.target).add()
        .build();

    private AnimationSlot slot = AnimationSlot.Action;
    private boolean sendToSelf;
    private Anchor target = Anchor.Caster;

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target) {
            case Caster -> stop(ctx, ctx.caster);
            case Self -> stop(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                    stop(ctx, ctx.targets[i]);
            }
        }
    }

    private void stop(AbilityContext ctx, Ref<EntityStore> ref)
    {
        if (ref != null && ref.isValid()) AnimationUtils.stopAnimation(ref, slot, sendToSelf, ctx.commandBuffer);
    }
}
