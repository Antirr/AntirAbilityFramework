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
import me.antir.abilityframework.builtin.ability.data.loadout.EquipResult;

import javax.annotation.Nullable;

/**
 * Slots an already-learned ability into a bar, for an item or station that arranges a loadout
 * without a UI.
 *
 * <pre>
 * { "Type": "EquipAbility", "Ability": "Fire_Ball", "Bar": "Technique", "Slot": 0 }
 * </pre>
 *
 * <p>{@code "Bar"} defaults to the focused bar and {@code "Slot"} to its first empty one. Every
 * refusal fails the interaction and tells the user why.
 */
public class EquipAbilityInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<EquipAbilityInteraction> CODEC = BuilderCodec
        .builder(EquipAbilityInteraction.class, EquipAbilityInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Ability", Codec.STRING, true),
            (i, v) -> i.ability = v != null ? v : "", i -> i.ability)
        .documentation("The learned ability to equip.").add()
        .append(new KeyedCodec<>("Bar", Codec.STRING),
            (i, v) -> i.bar = v, i -> i.bar)
        .documentation("Bar to equip into; omit for the focused bar.").add()
        .<Integer>append(new KeyedCodec<>("Slot", Codec.INTEGER),
            (i, v) -> i.slot = v != null ? v : -1, i -> i.slot < 0 ? null : i.slot)
        .documentation("Slot within the bar; omit for its first empty one.").add()
        .build();

    private String ability = "";
    @Nullable
    private String bar;
    private int slot = -1;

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
        EquipResult result = AbilityApi.equip(commandBuffer, entity,
            AbilityInteractions.tick(commandBuffer), this.bar, this.slot, this.ability);

        if (!result.isOk())
        {
            AbilityInteractions.fail(context);
            AbilityInteractions.tell(commandBuffer, entity, result.describe(this.ability, this.bar));
            return;
        }
        AbilityInteractions.tell(commandBuffer, entity, "Equipped " + this.ability + ".");
    }
}
