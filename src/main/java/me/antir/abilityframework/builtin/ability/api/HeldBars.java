package me.antir.abilityframework.builtin.ability.api;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.RootInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.input.InputState;
import me.antir.abilityframework.builtin.ability.data.cast.Modifiers;
import me.antir.abilityframework.builtin.ability.interactions.SetLoadoutInteraction;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which loadout bars a held item lights, read from the {@link SetLoadoutInteraction} in the item's
 * {@code SwapTo} (any such item is a kit; no table of kit ids).
 *
 * <ul>
 * <li>Read by {@code LoadoutSystems.LayerFocus} and by HUDs dimming panels. "Does the item reach this
 *     bar" differs from "is it focused": focus outlives the item, since {@code SetLoadout} is a write.</li>
 * <li>Cached per item id for the server's lifetime; the answer is a property of the asset.</li>
 * </ul>
 */
public final class HeldBars
{
    private static final String[] NO_BARS = new String[0];

    private static final Map<String, Kit> KITS = new ConcurrentHashMap<>();

    public static final Kit NONE = new Kit(Modifiers.NONE, "", NO_BARS, "", NO_BARS);

    private HeldBars() {}

    /**
     * What one item lights: the plain layer, and the one its modifier reaches.
     *
     * @param modifier the interned modifier that reaches {@link #chordBar()}, or {@link Modifiers#NONE}
     *                 for an item with one layer
     * @param bar      the plain layer's fallback bar, lit when no member of {@link #set()} was focused
     * @param set      the plain layer's bars; empty for a layer of one bar, which is {@link #bar()}
     */
    public record Kit(int modifier, @Nonnull String bar, @Nonnull String[] set,
                      @Nonnull String chordBar, @Nonnull String[] chordSet)
    {
        public boolean lightsAnything() {
            return !this.bar.isEmpty();
        }

        public boolean layered() {
            return this.modifier != Modifiers.NONE && !this.chordBar.isEmpty();
        }

        /** Whether this item reaches {@code barName} on either layer. */
        public boolean drives(@Nullable String barName)
        {
            if (barName == null || barName.isEmpty()) return false;
            return barName.equalsIgnoreCase(this.bar) || named(this.set, barName)
                || barName.equalsIgnoreCase(this.chordBar) || named(this.chordSet, barName);
        }

        /** Whether {@code barName} is on the layer reached by holding the modifier, or without it. */
        public boolean onLayer(@Nullable String barName, boolean chorded)
        {
            if (barName == null || barName.isEmpty()) return false;

            String fallback = chorded ? this.chordBar : this.bar;
            String[] bars = chorded ? this.chordSet : this.set;
            return barName.equalsIgnoreCase(fallback) || named(bars, barName);
        }

        @Nonnull
        public String barOn(boolean chorded) {
            return chorded ? this.chordBar : this.bar;
        }

        /** Empty for a layer of one bar. */
        @Nonnull
        public String[] setOn(boolean chorded) {
            return chorded ? this.chordSet : this.set;
        }

        private static boolean named(@Nonnull String[] names, @Nonnull String name)
        {
            for (String candidate : names)
            {
                if (candidate != null && candidate.equalsIgnoreCase(name)) return true;
            }
            return false;
        }
    }

    /** @return {@link #NONE} for anything that is not a loadout item; never null */
    @Nonnull
    public static Kit of(@Nullable String itemId)
    {
        if (itemId == null || itemId.isEmpty()) return NONE;

        Kit cached = KITS.get(itemId);
        if (cached != null) return cached;

        Kit found = resolve(itemId);
        KITS.put(itemId, found);
        return found;
    }

    public static boolean drives(@Nullable String itemId, @Nullable String barName) {
        return of(itemId).drives(barName);
    }

    /**
     * Whether {@code entity} holds the modifier for this item's second layer. Reads the live modifier
     * directly: the layer is declared by an interaction asset and is not in the chord table.
     */
    public static boolean chorded(@Nonnull Kit kit, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                                  @Nullable Ref<EntityStore> entity, long tick)
    {
        return kit.layered() && InputState.modifierNow(commandBuffer, entity, tick) == kit.modifier();
    }

    @Nonnull
    private static Kit resolve(@Nonnull String itemId)
    {
        Item item = Item.getAssetMap().getAsset(itemId);
        Map<InteractionType, String> authored = item != null ? item.getInteractions() : null;
        String rootId = authored != null ? authored.get(InteractionType.SwapTo) : null;

        RootInteraction root = rootId != null ? RootInteraction.getAssetMap().getAsset(rootId) : null;
        String[] ids = root != null ? root.getInteractionIds() : null;
        if (ids == null) return NONE;

        for (String id : ids)
        {
            if (id == null) continue;

            Interaction interaction = Interaction.getAssetMap().getAsset(id);
            if (!(interaction instanceof SetLoadoutInteraction focus)) continue;

            Kit kit = kitOf(focus);
            if (kit != NONE) return kit;
        }
        return NONE;
    }

    /** Public so the mapping can be tested without an asset map. */
    @Nonnull
    public static Kit kitOf(@Nullable SetLoadoutInteraction focus)
    {
        if (focus == null || focus.bar().isEmpty()) return NONE;

        SetLoadoutInteraction.Chord chord = focus.chord();
        // A chord with no modifier is inert; the plain layer still lights.
        boolean layered = chord != null && chord.modifier() != Modifiers.NONE && !chord.bar().isEmpty();

        return new Kit(layered ? chord.modifier() : Modifiers.NONE,
            focus.bar(), focus.restore(),
            layered ? chord.bar() : "", layered ? chord.restore() : NO_BARS);
    }
}
