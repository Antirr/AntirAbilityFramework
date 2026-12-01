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
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;

/**
 * Steps the caster's {@link AbilityLoadout} to the next (or previous) filled slot —
 * the "scroll through your slotted abilities" half of the Ability Focus item:
 *
 * <pre>
 * { "Type": "CycleAbilitySlot" }            // forward
 * { "Type": "CycleAbilitySlot", "Reverse": true }
 * </pre>
 */
public class CycleAbilitySlotInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<CycleAbilitySlotInteraction> CODEC = BuilderCodec.builder(
            CycleAbilitySlotInteraction.class, CycleAbilitySlotInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Reverse", Codec.BOOLEAN), (i, v) -> i.reverse = v != null && v, i -> i.reverse)
        .add()
        .build();

    private boolean reverse;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || !entity.isValid() || commandBuffer == null) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        AbilityLoadout loadout = commandBuffer.getComponent(entity, AbilityLoadout.getComponentType());
        if (loadout != null) loadout.migrateLegacy(commandBuffer, entity);
        if (loadout == null || loadout.isEmpty()) {
            context.getState().state = InteractionState.Failed;
            if (player != null) {
                player.sendMessage(Message.raw("Nothing slotted — /aaf slot set <slot> <ability>"));
            }
            return;
        }
        int slot = loadout.cycle(reverse ? -1 : 1);
        if (player != null && slot >= 0) {
            player.sendMessage(Message.raw("Selected " + loadout.selectedAbilityId(commandBuffer, entity)
                + " (slot " + (slot + 1) + "/" + loadout.activeBar().capacity()
                + (loadout.barCount() > 1 ? ", " + loadout.activeBar().name() : "") + ")"));
        }
    }
}
