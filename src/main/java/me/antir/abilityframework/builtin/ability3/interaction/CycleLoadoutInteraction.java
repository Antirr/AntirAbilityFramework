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
 * Switches the caster's {@link AbilityLoadout} to the next (or previous) CYCLABLE bar —
 * the "swap loadout" button. Bars flagged not cyclable ({@code LoadoutBar.cyclable(false)},
 * e.g. an XP/focus bar) are skipped, so this only ever lands on the bars meant to be
 * swapped between. After the swap, slot-cast buttons read from the new active bar.
 *
 * <pre>
 * { "Type": "CycleLoadout" }                 // forward
 * { "Type": "CycleLoadout", "Reverse": true }
 * </pre>
 */
public class CycleLoadoutInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<CycleLoadoutInteraction> CODEC = BuilderCodec.builder(CycleLoadoutInteraction.class, CycleLoadoutInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Reverse", Codec.BOOLEAN), (i, v) -> i.reverse = v != null && v, i -> i.reverse)
        .add()
        .build();

    private boolean reverse;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || !entity.isValid() || commandBuffer == null)
        {
            context.getState().state = InteractionState.Failed;
            return;
        }
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        AbilityLoadout loadout = commandBuffer.getComponent(entity, AbilityLoadout.getComponentType());
        if (loadout == null)
        {
            context.getState().state = InteractionState.Failed;
            return;
        }
        int index = loadout.cycleLoadout(reverse ? -1 : 1);
        if (index < 0)
        {
            context.getState().state = InteractionState.Failed;
            if (player != null) player.sendMessage(Message.raw("No other loadout to switch to"));
            return;
        }
        if (player != null)
            player.sendMessage(Message.raw("Loadout: " + loadout.activeBar().name()
                + " (" + (index + 1) + "/" + loadout.barCount() + ")"));
    }
}
