package me.antir.abilityframework.builtin.ability.interactions;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.AbilityApi;

import javax.annotation.Nullable;

/**
 * Takes an ability back on use: the respec token, the curse that strips a technique.
 *
 * <pre>
 * { "Type": "UnlearnAbility", "Ability": "Fire_Ball" }
 * { "Type": "UnlearnAbility", "Ability": "Fire_Ball", "Source": "tome:Flame" }
 * </pre>
 *
 * <p>With {@code "Source"} only that claim is dropped and the ability survives other claims; without
 * it the ability goes outright. Fails when nothing came off.
 */
public class UnlearnAbilityInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<UnlearnAbilityInteraction> CODEC = BuilderCodec
        .builder(UnlearnAbilityInteraction.class, UnlearnAbilityInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Ability", Codec.STRING, true),
            (i, v) -> i.ability = v != null ? v : "", i -> i.ability)
        .documentation("The ability id to take back.").add()
        .append(new KeyedCodec<>("Source", Codec.STRING),
            (i, v) -> i.source = v, i -> i.source)
        .documentation("Drop only this claim; the ability survives if anything else still claims it.").add()
        .build();

    private String ability = "";
    @Nullable
    private String source;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = AbilityInteractions.user(context);
        if (entity == null || this.ability.isEmpty())
        {
            AbilityInteractions.fail(context);
            return;
        }

        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        boolean removed = this.source != null && !this.source.isEmpty()
            ? AbilityApi.revoke(commandBuffer, entity, this.ability, this.source)
            : AbilityApi.unlearn(commandBuffer, entity, this.ability);

        if (!removed)
        {
            // Also reached by a source-scoped revoke that left other claims: nothing came off.
            AbilityInteractions.fail(context);
            return;
        }
        AbilityInteractions.tell(commandBuffer, entity, "Unlearned " + this.ability + ".");
    }
}
