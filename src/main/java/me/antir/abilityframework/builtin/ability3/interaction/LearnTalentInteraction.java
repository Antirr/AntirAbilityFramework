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
import me.antir.abilityframework.builtin.ability3.core.program.ModifierLedger;

/**
 * Grants a talent (ability modifier) on use — talent-book/relic style items:
 *
 * <pre>
 * "Interactions": { "Primary": { "Interactions": [
 *   { "Type": "LearnTalent", "Modifier": "FireburstSplit", "Source": "relic:EmberCore" } ] } }
 * </pre>
 *
 * {@code Source} defaults to the player grant; source-keyed grants are ref-counted so the talent
 * stays active while any source still grants it. Fails (so a "Failed" branch can react) when the
 * talent is already active. Pair with engine interactions to consume the item.
 */
public class LearnTalentInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<LearnTalentInteraction> CODEC = BuilderCodec.builder(
            LearnTalentInteraction.class, LearnTalentInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Modifier", Codec.STRING, true), (i, v) -> i.modifier = v, i -> i.modifier)
        .add()
        .append(new KeyedCodec<>("Source", Codec.STRING), (i, v) -> i.source = v, i -> i.source)
        .add()
        .build();

    private String modifier = "";
    private String source = ModifierLedger.PLAYER_SOURCE;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || !entity.isValid() || commandBuffer == null) {
            context.getState().state = InteractionState.Failed;
            return;
        }

        String grantSource = source == null || source.isEmpty() ? ModifierLedger.PLAYER_SOURCE : source;
        if (!AbilityBooks.learnModifier(commandBuffer, entity, modifier, grantSource)) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw("Learned talent " + modifier));
    }
}
