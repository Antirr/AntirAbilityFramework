package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * Contributes state-variant bits from a source beyond the built-in movement states
 * (moves-runners-dispatch design 6.1 extension): a channel being active, a marker carried,
 * an AbilityData flag set. Each provider CLAIMS variant names (by prefix) as {@link Variants}
 * interns them and records {@code name -> bit}; at resolution it ORs in whichever of its
 * bits currently hold for an entity.
 *
 * <p>Parameterisation ({@code "Flag:BlueFist"}, {@code "Channeling:Cast"}) is baked to bits
 * HERE, at intern time — so the press path stays a single {@code (bits & mask) == mask}
 * compare regardless of how a variant is sourced. Keep {@link #compute} to one component
 * read: it runs when a candidate move is variant-gated.
 */
public interface VariantProvider
{
    /** Whether this provider owns (and will {@link #bind}) the given variant name. */
    boolean owns(String name);

    /** Records a name this provider owns and the bit it was interned to (called once per name). */
    void bind(String name, int bit);

    /**
     * ORs in this provider's owned bits that currently hold for {@code entity}.
     * {@code neededMask} is the union of the candidate moves' masks — a provider whose owned
     * bits don't intersect it returns 0 without touching a component ({@code -1} = compute all).
     */
    int compute(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, int neededMask);
}
