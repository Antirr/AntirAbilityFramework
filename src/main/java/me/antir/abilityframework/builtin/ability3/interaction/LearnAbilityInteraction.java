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
 * Grants an ability on use — scroll/tome style items:
 *
 * <pre>
 * "Interactions": { "Primary": { "Interactions": [
 *   { "Type": "LearnAbility", "Ability": "fireburst", "Level": 1 } ] } }
 * </pre>
 *
 * Fails (so a "Failed" branch can react) when already learned. Pair with engine
 * interactions to consume the item.
 */
public class LearnAbilityInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<LearnAbilityInteraction> CODEC = BuilderCodec.builder(
            LearnAbilityInteraction.class, LearnAbilityInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Ability", Codec.STRING, true), (i, v) -> i.ability = v, i -> i.ability)
        .add()
        .<Integer>append(new KeyedCodec<>("Level", Codec.INTEGER), (i, v) -> i.level = v, i -> i.level)
        .add()
        .build();

    private String ability = "";
    private int level = 1;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || !entity.isValid() || commandBuffer == null) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        if (!AbilityApi.learn(commandBuffer, entity, ability, level)) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw("Learned " + ability));
    }
}
