package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.ProjectileReaction;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Removes a defender-side {@link ProjectileReaction} — releasing any projectile it was holding
 * (Stop) to resume flight: <pre>{ "Type": "RemoveProjectileReaction" }</pre>
 * Place on an ability's Execute/OnEnd so the deflect/parry window closes cleanly.
 */
public class RemoveProjectileReactionAction implements Action
{
    public static final BuilderCodec<RemoveProjectileReactionAction> CODEC = BuilderCodec.builder(RemoveProjectileReactionAction.class, RemoveProjectileReactionAction::new)
        .append(new KeyedCodec<>("ToCaster", Codec.BOOLEAN), (a, v) -> a.toCaster = v != null && v, a -> a.toCaster)
        .documentation("Remove from the caster instead of the targets (default: targets if any, else the caster).").add()
        .build();

    private boolean toCaster;

    @Override
    public void execute(AbilityContext ctx)
    {
        if (!toCaster && ctx.targetCount > 0)
        {
            for (int i = 0; i < ctx.targetCount; i++) removeFrom(ctx, ctx.targets[i]);
        }
        else
        {
            removeFrom(ctx, ctx.caster);
        }
    }

    private void removeFrom(AbilityContext ctx, Ref<EntityStore> target)
    {
        if (target != null && target.isValid())
            ctx.commandBuffer.tryRemoveComponent(target, ProjectileReaction.getComponentType());
    }
}
