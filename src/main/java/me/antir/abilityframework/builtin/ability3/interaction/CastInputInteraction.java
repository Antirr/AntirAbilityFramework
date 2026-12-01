package me.antir.abilityframework.builtin.ability3.interaction;

import com.hypixel.hytale.codec.builder.BuilderCodec;

/**
 * THE input seam (moves-runners-dispatch design 6.4): one interaction producing
 * {@code (entity, slotOrdinal, pressState)}. With a {@code Slot} it dispatches that
 * named input slot (move binds, overrides, combo hints); without one it is the plain
 * Focus press. A fixed {@code Ability} keeps the forced item-bound bypass. CastAbility
 * and CastMove remain as compatibility aliases of the same machinery.
 *
 * <pre>
 * { "Type": "CastInput", "Slot": "Primary" }
 * { "Type": "CastInput", "Ability": "sword_combo", "MaxChargeSeconds": 0.0 }
 * </pre>
 */
public class CastInputInteraction extends CastMoveInteraction
{
    public static final BuilderCodec<CastInputInteraction> CODEC = BuilderCodec.builder(
        CastInputInteraction.class, CastInputInteraction::new, CastMoveInteraction.ABSTRACT_CODEC).build();
}
