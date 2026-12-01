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
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;

/**
 * Removes a talent (ability modifier) on use:
 *
 * <pre>
 * "Interactions": { "Primary": { "Interactions": [
 *   { "Type": "RemoveTalent", "Modifier": "FireburstSplit", "Source": "relic:EmberCore" } ] } }
 * </pre>
 *
 * With a {@code Source} only that source's grant is removed (the talent stays active while other
 * sources remain); without one EVERY grant is removed. Fails when the entity doesn't hold the grant.
 */
public class RemoveTalentInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<RemoveTalentInteraction> CODEC = BuilderCodec.builder(
            RemoveTalentInteraction.class, RemoveTalentInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Modifier", Codec.STRING, true), (i, v) -> i.modifier = v, i -> i.modifier)
        .add()
        .append(new KeyedCodec<>("Source", Codec.STRING), (i, v) -> i.source = v, i -> i.source)
        .add()
        .build();

    private String modifier = "";
    private String source = "";

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || !entity.isValid() || commandBuffer == null) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        boolean removed = source == null || source.isEmpty()
            ? AbilityBooks.unlearnModifier(commandBuffer, entity, modifier)
            : AbilityBooks.unlearnModifier(commandBuffer, entity, modifier, source);
        if (!removed) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw("Removed talent " + modifier));
    }
}
