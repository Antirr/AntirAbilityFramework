package me.antir.abilityframework.builtin.ability3.interaction;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.data.CastResult;

/**
 * A {@link CastAbilityInteraction} that casts a FIXED loadout slot of the caster's
 * active bar rather than the highlighted selection — the per-button half of the loadout
 * (a weapon's Ability1/2/3 each cast their own slot). Everything else (charge, hold
 * detection, the press-time gate) is inherited unchanged.
 *
 * <p>Resolution (see {@link AbilityLoadout#abilityIdAtSlot}): the active bar — or, with a
 * {@code "Bar"}, that named bar regardless of the active selection — is asked for
 * {@code Slot}; a slot index the bar can't hold (or one that holds nothing) casts nothing
 * — the interaction finishes quietly, with no fall-back to slot 0. Unlike a fixed-ability
 * {@link CastAbilityInteraction} this is NOT forced: the resolved ability must be learned
 * (it came from the caster's own loadout) and is gated normally.
 *
 * <pre>
 * { "Type": "CastAbilityAtSlot", "Slot": 0, "MaxChargeSeconds": 0.0 }
 * // read a specific bar (a code-managed weapon moveset), not the active one:
 * { "Type": "CastAbilityAtSlot", "Bar": "Weapon", "Slot": 1 }
 * </pre>
 */
public class CastAbilityAtSlotInteraction extends CastAbilityInteraction
{
    public static final BuilderCodec<CastAbilityAtSlotInteraction> CODEC = BuilderCodec.builder(
            CastAbilityAtSlotInteraction.class, CastAbilityAtSlotInteraction::new, CastAbilityInteraction.CODEC)
        .append(new KeyedCodec<>("Slot", Codec.SHORT), (i, v) -> i.slot = v != null ? v : 0, i -> i.slot)
        .documentation("Active-bar slot index to cast (casts nothing when the bar has no such slot).").add()
        .append(new KeyedCodec<>("Bar", Codec.STRING), (i, v) -> i.bar = v != null ? v : "", i -> i.bar)
        .documentation("Bar name to read instead of the active bar (casts nothing when absent from the layout).").add()
        .afterDecode(CastAbilityAtSlotInteraction::internOrdinal)
        .build();

    private short slot;
    private String bar = "";
    private int pressOrdinal = SlotRegistry.FOCUS;

    /** Each loadout key is its own input slot, so per-key combos chain independently. */
    private void internOrdinal()
    {
        pressOrdinal = SlotRegistry.id(
            (bar.isEmpty() ? "Loadout" : bar) + "#" + slot);
    }

    @Override
    protected int pressOrdinal()
    {
        return pressOrdinal;
    }

    /** An empty weapon-ability button finishes quietly — no "nothing slotted" chat spam. */
    @Override
    protected String emptySelectionMessage()
    {
        return null;
    }

    /** Clicking during a combo stage's recovery is pacing, not an error — BUSY stays quiet. */
    @Override
    protected boolean reportGateFailure(CastResult result)
    {
        return result != CastResult.BUSY;
    }

    /** The ability in the chosen slot of the named (or active) bar, or "" when absent. */
    @Override
    protected String resolveAbility(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster)
    {
        AbilityLoadout loadout = commandBuffer.getComponent(caster, AbilityLoadout.getComponentType());
        if (loadout == null) return "";
        return bar.isEmpty()
            ? loadout.abilityIdAtSlot(commandBuffer, caster, slot)
            : loadout.abilityIdAtSlot(commandBuffer, caster, bar, slot);
    }
}
