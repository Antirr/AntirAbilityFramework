package me.antir.abilityframework.builtin.ability3.interaction;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;

/**
 * Grants experience to a learned ability on use — XP-tome style items:
 *
 * <pre>
 * "Interactions": { "Primary": { "Interactions": [
 *   { "Type": "GrantAbilityExperience", "Ability": "fireburst", "Amount": 25 } ] } }
 * </pre>
 *
 * The amount runs through the normal progression funnel: {@code AbilityExperienceEvent} listeners can
 * scale or cancel it, and level jumps fire {@code AbilityLevelUpEvent}. Fails when the ability isn't
 * learned. Pair with engine interactions to consume the item.
 */
public class GrantAbilityExperienceInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<GrantAbilityExperienceInteraction> CODEC = BuilderCodec.builder(
            GrantAbilityExperienceInteraction.class, GrantAbilityExperienceInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Ability", Codec.STRING, true), (i, v) -> i.ability = v, i -> i.ability)
        .add()
        .<Integer>append(new KeyedCodec<>("Amount", Codec.INTEGER), (i, v) -> i.amount = v, i -> i.amount)
        .add()
        .build();

    private String ability = "";
    private int amount = 1;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || !entity.isValid() || commandBuffer == null) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        Store<EntityStore> store = commandBuffer.getStore();
        // grantExperience returns 0 both for "applied without levelling" and "not learned" — check the book.
        if (!AbilityBooks.knows(store, entity, ability)) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        AbilityApi.grantExperience(store, commandBuffer, entity, ability, amount);
    }
}
