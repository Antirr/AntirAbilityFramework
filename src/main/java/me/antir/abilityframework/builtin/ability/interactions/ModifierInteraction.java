package me.antir.abilityframework.builtin.ability.interactions;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.ChargingInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.input.InputState;
import me.antir.abilityframework.builtin.ability.data.cast.Modifiers;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nonnull;

/**
 * A modifier key: while held it re-points every other button on the kit, and it casts nothing itself
 * (a key that also fired would make every chord ambiguous).
 *
 * <pre>
 * "Ability4": {
 *   "Interactions": [ { "Type": "Modifier", "Name": "Alt", "AllowIndefiniteHold": true } ],
 *   "RequireNewClick": true
 * }
 * </pre>
 *
 * <ul>
 * <li>{@link Modifiers} derives a chord id from (button, modifier) at compile, so a move writing
 *     {@code "Interaction": "Use", "Modifier": "Alt"} binds an ordinary input id. An ability with no
 *     chord falls through to the plain button.</li>
 * <li>Asks the {@link InputState} echo latch first like {@link CastAbilityInteraction}: a phantom
 *     modifier would silently re-point the whole kit.</li>
 * </ul>
 */
public class ModifierInteraction extends ChargingInteraction
{
    public static final BuilderCodec<ModifierInteraction> CODEC;

    /** The modifier this key holds, interned at decode. {@link Modifiers#NONE} makes the key inert. */
    private int modifier = Modifiers.NONE;

    public ModifierInteraction()
    {
        this.displayProgress = false;
        // The engine default would cancel this hold on the very click it exists to modify.
        this.cancelOnOtherClick = false;
        // Otherwise the client reports only the press, never the hold.
        this.allowIndefiniteHold = true;
    }

    @Override
    protected void tick0(boolean firstRun, float time, @Nonnull InteractionType type,
                         @Nonnull InteractionContext context, @Nonnull CooldownHandler cooldownHandler)
    {
        super.tick0(firstRun, time, type, context, cooldownHandler);

        Ref<EntityStore> entity = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || !entity.isValid() || commandBuffer == null) return;
        if (this.modifier == Modifiers.NONE) return;

        // Echo from a binding change. A dead end rather than a release, so an echo cannot clear a
        // modifier the player is genuinely holding.
        if (InputState.blocked(context, commandBuffer, entity, type))
        {
            AbilityInteractions.fail(context);
            return;
        }

        ComponentType<EntityStore, InputState> componentType = InputState.getComponentType();
        if (componentType == null) return;

        boolean over = AbilityInteractions.cancelled(context) || context.getState().state == InteractionState.Finished;

        if (over)
        {
            InputState hold = commandBuffer.getComponent(entity, componentType);
            if (hold != null) hold.releaseModifier();
            return;
        }

        // PendingAttach: a command buffer cannot see its own pending adds.
        long tick = AbilityInteractions.tick(commandBuffer);
        InputState hold = PendingAttach.attach(commandBuffer, entity, componentType, InputState::new, tick);
        if (hold != null) hold.assertHeld(this.modifier, tick);
    }

    static
    {
        CODEC = BuilderCodec.builder(ModifierInteraction.class, ModifierInteraction::new, ChargingInteraction.CODEC)
                .append(new KeyedCodec<>("Name", Codec.STRING),
                    (i, v) -> i.modifier = Modifiers.intern(v),
                    i -> i.modifier == Modifiers.NONE ? null : Modifiers.name(i.modifier))
                .documentation("The modifier this key holds — the spelling a move's \"Modifier\" names. "
                    + "Interned, so a key naming a modifier no move chords against is simply inert. "
                    + "Omit and the key does nothing at all.").add()
                .build();
    }
}
