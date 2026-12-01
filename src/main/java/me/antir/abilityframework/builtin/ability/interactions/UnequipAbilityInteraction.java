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
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;

import javax.annotation.Nullable;

/**
 * Takes an ability off a bar; it stays learned.
 *
 * <pre>
 * { "Type": "UnequipAbility", "Ability": "Fire_Ball" }
 * { "Type": "UnequipAbility", "Bar": "Technique", "Slot": 2 }
 * </pre>
 *
 * <p>Naming an ability takes it off every bar; a bar and slot empties that slot. Neither given fails
 * rather than guessing.
 */
public class UnequipAbilityInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<UnequipAbilityInteraction> CODEC = BuilderCodec
        .builder(UnequipAbilityInteraction.class, UnequipAbilityInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Ability", Codec.STRING),
            (i, v) -> i.ability = v, i -> i.ability)
        .documentation("Take this ability off every bar. Omit and give Bar/Slot to empty one slot.").add()
        .append(new KeyedCodec<>("Bar", Codec.STRING),
            (i, v) -> i.bar = v, i -> i.bar)
        .documentation("Bar to empty a slot in; omit for the focused bar.").add()
        .<Integer>append(new KeyedCodec<>("Slot", Codec.INTEGER),
            (i, v) -> i.slot = v != null ? v : -1, i -> i.slot < 0 ? null : i.slot)
        .documentation("Slot to empty.").add()
        .build();

    @Nullable
    private String ability;
    @Nullable
    private String bar;
    private int slot = -1;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = AbilityInteractions.user(context);
        if (entity == null)
        {
            AbilityInteractions.fail(context);
            return;
        }

        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        AbilityLoadoutComponent loadout = commandBuffer.getComponent(entity, AbilityLoadoutComponent.getComponentType());
        if (this.ability != null && !this.ability.isEmpty())
        {
            int removed = loadout != null ? loadout.unequipEverywhere(this.ability) : 0;
            if (removed == 0)
            {
                AbilityInteractions.fail(context);
                return;
            }
            AbilityInteractions.tell(commandBuffer, entity, "Unequipped " + this.ability + ".");
            return;
        }

        if (this.slot < 0)
        {
            AbilityInteractions.fail(context);
            return;
        }

        String was = loadout != null ? loadout.unequip(this.bar, this.slot) : null;
        if (was == null)
        {
            AbilityInteractions.fail(context);
            return;
        }
        AbilityInteractions.tell(commandBuffer, entity, "Unequipped " + was + ".");
    }
}
