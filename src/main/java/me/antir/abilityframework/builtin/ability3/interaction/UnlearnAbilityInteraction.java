package me.antir.abilityframework.builtin.ability3.interaction;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;

/**
 * Removes a learned ability on use — the inverse of {@code LearnAbility}:
 *
 * <pre>
 * "Interactions": { "Primary": { "Interactions": [
 *   { "Type": "UnlearnAbility", "Ability": "fireburst" } ] } }
 * </pre>
 *
 * Routes through {@code AbilityApi.unlearn}, which also clears loadout slots, pending unlock
 * requirements, and tame data. Fails when the ability isn't learned.
 */
public class UnlearnAbilityInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<UnlearnAbilityInteraction> CODEC = BuilderCodec.builder(
            UnlearnAbilityInteraction.class, UnlearnAbilityInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Ability", Codec.STRING, true), (i, v) -> i.ability = v, i -> i.ability)
        .add()
        .build();

    private String ability = "";

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || !entity.isValid() || commandBuffer == null) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        if (!AbilityApi.unlearn(commandBuffer.getStore(), commandBuffer, entity, ability)) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw("Unlearned " + ability));
    }
}
