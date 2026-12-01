package me.antir.abilityframework.builtin.ability.interactions;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.ability.components.runtime.input.InputState;
import me.antir.abilityframework.builtin.ability.data.cast.Modifiers;

import javax.annotation.Nullable;

/**
 * Steps focus to another loadout bar.
 *
 * <pre>
 * // every cyclable bar, in layout order:
 * { "Type": "CycleBar" }
 * // backwards:
 * { "Type": "CycleBar", "Direction": -1 }
 * // a closed cycle over named bars, in the order named:
 * { "Type": "CycleBar", "Bars": [ "Techniques", "Techniques1" ] }
 * // a second cycle while a modifier is held (matches CastAbilityInteraction's Chord):
 * { "Type": "CycleBar", "Bars": [ "Techniques", "Techniques1" ],
 *   "Chord": { "Modifier": "Alt", "Bars": [ "Utility", "Utility1" ] } }
 * </pre>
 *
 * <ul>
 * <li>Without {@code Bars} it skips bars with {@code "Cyclable": false}; with {@code Bars} it ignores
 *     that flag (the flag only keeps system bars out of the ambient cycle).</li>
 * <li>Fails when nothing else was reachable (a lone bar, or names matching no installed bar).</li>
 * </ul>
 */
public class CycleLoadoutInteraction extends SimpleInstantInteraction
{
    private static final String[] NO_BARS = new String[0];

    public static final BuilderCodec<CycleLoadoutInteraction> CODEC = BuilderCodec
        .builder(CycleLoadoutInteraction.class, CycleLoadoutInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Bars", new ArrayCodec<>(Codec.STRING, String[]::new)),
            (i, v) -> i.bars = v != null ? v : NO_BARS, i -> i.bars.length == 0 ? null : i.bars)
        .documentation("An explicit cycle order; omit to walk every cyclable bar in layout order.").add()
        .<Integer>append(new KeyedCodec<>("Direction", Codec.INTEGER),
            (i, v) -> i.direction = v != null && v < 0 ? -1 : 1, i -> i.direction < 0 ? -1 : null)
        .documentation("1 forwards (default), -1 backwards.").add()
        .append(new KeyedCodec<>("Chord", Chord.CODEC), (i, v) -> i.chord = v, i -> i.chord)
        .documentation("A second cycle for the same key, reached by holding a modifier — the layer key a "
            + "kit's slot keys chord against. Omit and the key has one cycle.").add()
        .build();

    private String[] bars = NO_BARS;
    private int direction = 1;
    @Nullable
    private Chord chord;

    /** The other cycle this key has, and the modifier that reaches it. */
    private static final class Chord
    {
        /** The modifier that arms it, interned. {@link Modifiers#NONE} makes the block inert. */
        private int modifier = Modifiers.NONE;
        private String[] bars = NO_BARS;
        private int direction = 1;

        private Chord() {}

        private static final BuilderCodec<Chord> CODEC = BuilderCodec
            .builder(Chord.class, Chord::new)
            .append(new KeyedCodec<>("Modifier", Codec.STRING),
                (c, v) -> c.modifier = Modifiers.intern(v),
                c -> c.modifier == Modifiers.NONE ? null : Modifiers.name(c.modifier))
            .documentation("The modifier key that arms this cycle — the Name a Modifier root holds.").add()
            .append(new KeyedCodec<>("Bars", new ArrayCodec<>(Codec.STRING, String[]::new)),
                (c, v) -> c.bars = v != null ? v : NO_BARS, c -> c.bars.length == 0 ? null : c.bars)
            .documentation("The chorded cycle order; omit to walk every cyclable bar in layout order.").add()
            .<Integer>append(new KeyedCodec<>("Direction", Codec.INTEGER),
                (c, v) -> c.direction = v != null && v < 0 ? -1 : 1, c -> c.direction < 0 ? -1 : null)
            .documentation("1 forwards (default), -1 backwards.").add()
            .build();
    }

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        // Same echo guard as CastAbilityInteraction.
        Ref<EntityStore> entity = AbilityInteractions.user(context);
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || InputState.blocked(context, commandBuffer, entity, type))
        {
            AbilityInteractions.fail(context);
            return;
        }

        // Which cycle the press means. Read live (modifierNow): the layer never enters the chord table.
        Chord layer = this.chord;
        boolean chorded = layer != null && AbilityInteractions.layerHeld(commandBuffer, entity, layer.modifier);

        String[] names = chorded ? layer.bars : this.bars;
        int step = chorded ? layer.direction : this.direction;

        // An entity on Ability7 cycles ITS bars: the gen-4 loadout no longer holds the techniques.
        if (me.antir.abilityframework.builtin.ability.npc.NpcAbility7.running()
            && me.antir.abilityframework.builtin.ability7.Ability7.config().barCount() > 1
            && commandBuffer.getComponent(entity, me.antir.abilityframework.builtin.ability7.Ability7.abilitySetType()) != null)
        {
            me.antir.abilityframework.builtin.ability7.api.Ability7Api.cycleBar(commandBuffer, entity, step >= 0 ? 1 : -1);
            return;
        }

        if (AbilityApi.cycleBar(commandBuffer, entity, names, step) == null) AbilityInteractions.fail(context);
    }
}
