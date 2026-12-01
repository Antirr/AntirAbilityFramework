package me.antir.abilityframework.builtin.ability3.data.calc;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * A runtime scalar (design doc 4.6): anything whose value depends on live state — caster
 * stats, target distance, missing health, charge — is a Calculator. Everything that only
 * depends on level is a {@link ScaledFloat} instead; the
 * two never blur.
 *
 * <p>Calculators are shared flyweights: one instance serves every caster, so they must be
 * stateless after {@link #link} and thread-confined state belongs in the context or in
 * thread-locals.
 *
 * <p>Referenced from actions/costs via {@link CalculatorRef}: either inline JSON
 * ({@code {"Type": "Stat", ...}}, decoded through
 * {@code AbilityRegistries.CALCULATORS}) or by name ({@code "FireSpellDamage"}, looked up
 * in {@link Calculators} at link time).
 */
public interface Calculator
{
    /**
     * Computes the scalar for this evaluation.
     *
     * @param target the per-target subject, or {@code null} when there is no victim in
     *               scope (cost evaluation, caster-only contexts). Target-reading
     *               calculators must fall back to the caster when null/invalid.
     */
    float compute(AbilityContext ctx, Ref<EntityStore> target);

    /** Resolve smart fields (stat/attribute/curve/param references). Errors fail the load. */
    default void link(LinkContext ctx) {
    }
}
