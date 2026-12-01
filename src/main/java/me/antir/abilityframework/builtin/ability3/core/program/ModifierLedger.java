package me.antir.abilityframework.builtin.ability3.core.program;

import me.antir.abilityframework.builtin.ability3.component.book.AbilityModifiers;

/**
 * The four questions {@link AbilityDefinitions#variantFor} asks of a modifier grant ledger — and
 * the only part of a ledger that program resolution has ever needed.
 *
 * <p>Extracted so variant resolution stops naming a concrete owner. Resolving a variant needs to
 * know which modifiers are granted, which are switched on, and which are scoped to one ability; it
 * has never needed slots, levels, cooldowns or anything else the book carries. With that stated as
 * an interface, the same resolver served the legacy {@code AbilityBook} and now the standalone
 * {@link AbilityModifiers} component during the
 * cutover, with no duplicated resolver and no cast.
 *
 * <p>The source-key vocabulary lives here too, because a grant's provenance is a property of the
 * ledger rather than of whoever happens to hold it.
 */
public interface ModifierLedger
{
    /** Source key for grants made without an explicit source (commands, legacy saves). */
    String PLAYER_SOURCE = "player";
    /**
     * Source prefix that SCOPES a grant to one ability: a grant under {@code "ability:<abilityId>"}
     * applies its modifier to exactly that ability — ignoring the modifier's {@code Target} — and to
     * nothing else. The generic sibling of {@code "trait:X"}/{@code "title:Y"} provenance; the
     * modifier-socket layer builds on it, but any granter may scope.
     */
    String ABILITY_SCOPE_PREFIX = "ability:";

    /** The source key that scopes a grant to the given ability. */
    static String scopedSource(String abilityId) {
        return ABILITY_SCOPE_PREFIX + abilityId;
    }

    /** The distinct ACTIVE modifier ids, deduplicated across sources. */
    String[] modifiers();

    /** Distinct modifier ids granted under this ability's scope, in grant order. */
    String[] modifiersScopedTo(String abilityId);

    /** The player's per-modifier on/off switch; default ON, orthogonal to whether it is granted. */
    boolean isModifierEnabled(String modifierId);

    /**
     * True when the modifier is granted ONLY under ability scopes (it never applies globally): the
     * variant resolver drops such ids from the Target-matched pass so a scoped grant cannot leak
     * onto other abilities the modifier happens to Target.
     */
    boolean isModifierScopedOnly(String modifierId);

    /** Bumped whenever grants change; cached variant programs key off it. */
    int modifierGeneration();
}
