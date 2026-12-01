package me.antir.abilityframework.builtin.ability3.npc;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.dispatch.VariantProvider;
import me.antir.abilityframework.builtin.ability3.core.dispatch.Variants;

/**
 * Contributes the variant bits an NPC's CURRENT press asked for ({@code CastAbility}'s
 * {@code Variants} list, parked on {@link NpcAbilityIntent#variantMask}) — the AI's stand-in
 * for the inputs a player holds while pressing.
 *
 * <p>Needed because slot resolution reads variants off LIVE state: a player selects the crouch
 * variant of a slot by actually crouching, and an evaluator has no crouch key. Without this an
 * NPC can only ever reach a slot's unconditioned fallback, so every {@code "Variants":
 * ["Sneaking"]} move in the game is dead to it — including the ones that ARE the interesting
 * half of a slot (the domain's Vows wheel, a stance-swapped fist).
 *
 * <p>Owns no NAMES on purpose. Provider ownership exists so a name can be bound to one source,
 * but the core movement bits are interned in {@link Variants}' static initialiser before any
 * provider registers, so {@code "Sneaking"} can never be claimed — and claiming a prefixed
 * alias instead would force moves to declare a second, NPC-only variant name for the same
 * intent. Contributing bits without owning names keeps ONE spelling authored on the move and
 * lets both casters reach it their own way. {@link #compute} still runs for every provider,
 * ownership or not.
 */
public final class NpcIntentVariantProvider implements VariantProvider
{
    @Override
    public boolean owns(String name) {
        return false;
    }

    @Override
    public void bind(String name, int bit) {
        // Owns nothing to bind — the mask arrives per press, already resolved to bits.
    }

    @Override
    public int compute(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, int neededMask)
    {
        NpcAbilityIntent intent = accessor.getComponent(entity, NpcAbilityIntent.getComponentType());
        if (intent == null || intent.variantMask == 0) return 0;
        return neededMask < 0 ? intent.variantMask : intent.variantMask & neededMask;
    }
}
