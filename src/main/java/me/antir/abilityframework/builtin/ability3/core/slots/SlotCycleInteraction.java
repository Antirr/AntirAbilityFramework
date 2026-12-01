package me.antir.abilityframework.builtin.ability3.core.slots;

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
import me.antir.abilityframework.builtin.ability3.core.dispatch.InputArm;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;

/**
 * The Pick (middle-click) button: cycles the caster's <i>active</i> loadout bar to the next bar <b>within
 * the same {@link SlotGroup group}</b> — a group with two bars toggles between them, a single-bar group
 * stays put. Scoped by {@link SlotLayoutRegistry#groupOfBar} on the currently active bar (which
 * {@link SlotHeldSystem} keeps aligned to the held item), so it never crosses group boundaries. The
 * concrete groups are content-registered against {@link SlotLayoutRegistry}.
 *
 * <pre>
 * { "Type": "SlotCycle" }
 * </pre>
 */
public class SlotCycleInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<SlotCycleInteraction> CODEC = BuilderCodec.builder(
        SlotCycleInteraction.class, SlotCycleInteraction::new, SimpleInstantInteraction.CODEC).build();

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
        // See CastAbilityInteraction: a key already held when its binding changed starts this chain by
        // itself, which would silently cycle the player's bar the instant they swapped items.
        if (InputArm.blocked(context, commandBuffer, entity, type))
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
        SlotLayoutRegistry.install(loadout);
        loadout.migrateLegacy(commandBuffer, entity);

        int active = loadout.activeBarIndex();
        String group = SlotLayoutRegistry.groupOfBar(loadout.bar(active).name());
        SlotGroup groupDef = SlotLayoutRegistry.group(group);
        boolean quiet = groupDef != null && groupDef.isQuiet();
        int[] bars = SlotLayoutRegistry.barsInGroup(loadout, group);
        if (bars.length <= 1)
        {
            context.getState().state = InteractionState.Failed;
            if (player != null) player.sendMessage(Message.raw("Only one loadout in this set"));
            return;
        }

        int pos = 0;
        for (int i = 0; i < bars.length; i++)
            if (bars[i] == active) pos = i;
        int next = bars[(pos + 1) % bars.length];
        loadout.setActiveBar(next);
        loadout.clearHighlight(); // new loadout starts unselected — tap a slot to arm it

        if (player != null && !quiet)
            player.sendMessage(Message.raw("Loadout: "
                + SlotLayoutRegistry.describe(loadout, commandBuffer, entity, loadout.bar(next).name())));
    }
}
