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
import me.antir.abilityframework.builtin.ability.data.cast.Modifiers;

import javax.annotation.Nullable;

/**
 * Focuses a loadout bar by name; every slotless press addresses it from then on. Typically authored
 * on the item's own {@code SwapTo} root, which the engine forks after the hotbar slot changed.
 *
 * <pre>
 * { "Type": "SetLoadout", "Bar": "Utility" }
 * { "Type": "SetLoadout", "Bar": "Techniques", "Slot": 0 }
 * // an item whose own key cycles a pair: land where the player left the cycle
 * { "Type": "SetLoadout", "Bar": "Techniques", "Restore": [ "Techniques", "Techniques1" ] }
 * // a layered kit: while the modifier is held, light the other layer
 * { "Type": "SetLoadout", "Bar": "Techniques", "Restore": [ "Techniques", "Techniques1" ],
 *   "Chord": { "Modifier": "Alt", "Bar": "Utility", "Restore": [ "Utility", "Utility1" ] } }
 * </pre>
 *
 * <ul>
 * <li>A write, not a lease: focus stays put after the item leaves the hand.</li>
 * <li>{@code Restore} lands on the set member the owner focused most recently, else {@code Bar}. The
 *     memory is the owner's ({@code AbilityLoadoutComponent.focusHistory}), not the item stack's.</li>
 * <li>{@code Slot} applies afterwards to whichever bar was landed on.</li>
 * <li>Fails when the entity has no loadout or no such bar.</li>
 * <li>{@code Chord}: slot keys resolve their bar without claiming focus, so without this the mouse
 *     and HUD stay on the unaddressed layer. With it, focus becomes a lease while the item is held:
 *     {@code LoadoutSystems.LayerFocus} re-derives it every tick, overriding focus set elsewhere.</li>
 * </ul>
 */
public class SetLoadoutInteraction extends SimpleInstantInteraction
{
    private static final String[] NO_BARS = new String[0];

    public static final BuilderCodec<SetLoadoutInteraction> CODEC = BuilderCodec
        .builder(SetLoadoutInteraction.class, SetLoadoutInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Bar", Codec.STRING, true),
            (i, v) -> i.bar = v != null ? v : "", i -> i.bar)
        .documentation("The bar to focus.").add()
        .<Integer>append(new KeyedCodec<>("Slot", Codec.INTEGER),
            (i, v) -> i.slot = v != null ? v : -1, i -> i.slot < 0 ? null : i.slot)
        .documentation("Also select this slot within the bar; omit to leave the bar's own selection alone.").add()
        .append(new KeyedCodec<>("Restore", new ArrayCodec<>(Codec.STRING, String[]::new)),
            (i, v) -> i.restore = v != null ? v : NO_BARS, i -> i.restore.length == 0 ? null : i.restore)
        .documentation("This item's own set of bars. Focuses whichever of them the owner had focused most recently, "
            + "falling back to Bar; omit to always focus Bar.").add()
        .append(new KeyedCodec<>("Chord", Chord.CODEC), (i, v) -> i.chord = v, i -> i.chord)
        .documentation("The OTHER layer this item lights, and the modifier key that reaches it — the same "
            + "modifier its slot keys chord against. Omit and the item lights one bar.").add()
        .build();

    private String bar = "";
    private int slot = -1;
    private String[] restore = NO_BARS;

    /** The layer, or null for an item that lights one bar. */
    @Nullable
    private Chord chord;

    /**
     * The second layer: which bar this item lights while a modifier is held. Has no {@code Slot}: moving
     * the cursor on each reveal would undo the utility keys' selection.
     */
    public static final class Chord
    {
        private int modifier = Modifiers.NONE;
        private String bar = "";
        private String[] restore = NO_BARS;

        private Chord() {}

        private static final BuilderCodec<Chord> CODEC = BuilderCodec
            .builder(Chord.class, Chord::new)
            .append(new KeyedCodec<>("Modifier", Codec.STRING),
                (c, v) -> c.modifier = Modifiers.intern(v),
                c -> c.modifier == Modifiers.NONE ? null : Modifiers.name(c.modifier))
            .documentation("The modifier held to reach this layer — the Name of the kit's Modifier key. "
                + "Omit and the chord is inert.").add()
            .append(new KeyedCodec<>("Bar", Codec.STRING, true),
                (c, v) -> c.bar = v != null ? v : "", c -> c.bar)
            .documentation("The bar the layer lights.").add()
            .append(new KeyedCodec<>("Restore", new ArrayCodec<>(Codec.STRING, String[]::new)),
                (c, v) -> c.restore = v != null ? v : NO_BARS, c -> c.restore.length == 0 ? null : c.restore)
            .documentation("The layer's own set of bars, when its cycle key walks more than one. Lights "
                + "whichever of them the owner was on most recently, falling back to Bar.").add()
            .build();

        /** The interned modifier, or {@link Modifiers#NONE} for a chord nothing can reach. */
        public int modifier() {
            return this.modifier;
        }

    /** Fallback when none of {@link #restore()} has ever been focused. */
        public String bar() {
            return this.bar;
        }

        /** The layer's bars, most-recently-focused first; empty for a layer of one bar. */
        public String[] restore() {
            return this.restore;
        }
    }

    /** The layer this item lights while its modifier is held, or null. Read by {@code LayerFocus}. */
    @Nullable
    public Chord chord() {
        return this.chord;
    }

    /** The bar this item lights unchorded. */
    public String bar() {
        return this.bar;
    }

    /** The unchorded set, most-recently-focused first; empty for an item of one bar. */
    public String[] restore() {
        return this.restore;
    }

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = AbilityInteractions.user(context);
        if (entity == null || this.bar.isEmpty())
        {
            AbilityInteractions.fail(context);
            return;
        }

        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();

        // A swap made with the layer key already down lands on the layer (read live via modifierNow).
        Chord layer = this.chord;
        boolean chorded = layer != null && AbilityInteractions.layerHeld(commandBuffer, entity, layer.modifier);

        String wantBar = chorded ? layer.bar : this.bar;
        String[] wantSet = chorded ? layer.restore : this.restore;

        // Check focus, not the return: setActiveBar answers "did it move", and re-focusing is success.
        String landed;
        if (wantSet.length > 0)
        {
            landed = AbilityApi.restoreBar(commandBuffer, entity, wantSet, wantBar);
        }
        else
        {
            AbilityApi.focusBar(commandBuffer, entity, wantBar);
            landed = AbilityApi.activeBar(commandBuffer, entity);
            if (!wantBar.equalsIgnoreCase(landed)) landed = null;
        }

        if (landed == null)
        {
            AbilityInteractions.fail(context);
            return;
        }

        // The bar actually landed on: with Restore it may differ from the authored one.
        if (this.slot >= 0) AbilityApi.select(commandBuffer, entity, landed, this.slot);
    }
}
