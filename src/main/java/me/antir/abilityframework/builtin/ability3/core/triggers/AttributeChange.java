package me.antir.abilityframework.builtin.ability3.core.triggers;

/**
 * The payload of the attribute families (ON_ATTRIBUTE_CHANGED / ON_ATTRIBUTE_THRESHOLD):
 * the changed type index, the old→new pair (which IS the crossing, so no per-slot edge
 * state is kept), and the effective bounded max for Percent thresholds (0 = unbounded).
 *
 * <p>Top-level rather than nested on either trigger because both families read it, and
 * hanging it off one of them would make the other's import read like a dependency it
 * doesn't have.
 */
public record AttributeChange(int typeIndex, double oldValue, double newValue, double boundMax)
{}
