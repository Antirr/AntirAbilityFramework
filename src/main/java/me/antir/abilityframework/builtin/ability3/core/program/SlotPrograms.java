package me.antir.abilityframework.builtin.ability3.core.program;

import me.antir.abilityframework.builtin.ability3.component.book.AbilityModifiers;
import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;

/**
 * The per-slot resolved programs and the two dispatch masks derived from them — a pure CACHE, with
 * nothing persisted and nothing that cannot be rebuilt from (id table, modifier ledger, definitions
 * generation).
 *
 * <p>This is the half of the old {@code AbilityPrograms} god-object that is not the grant ledger (now
 * {@code AbilityModifiers}). The two were
 * held together because {@code modifierGeneration} invalidates this cache; splitting them keeps
 * that as an ARGUMENT rather than a field neighbour, which is what lets the ledger
 * ({@link AbilityModifiers}) be absent on the
 * overwhelming majority of entities while their programs still resolve.
 *
 * <p>Indexed by SLOT and sized against the id table, so it lives with
 * {@link AbilitySlots} — the component that owns
 * slot identity — and the rebuild takes the ids as an argument rather than holding a back-reference.
 *
 * <p>Staleness is keyed on BOTH generations: definitions recompiling changes what a program is, and
 * a grant change changes which variant of it this entity runs. An absent ledger contributes
 * generation 0, which never goes stale — correct, because an entity with no grants always runs the
 * base program.
 */
public final class SlotPrograms
{
    private AbilityProgram[] programs;
    /** Cached OR of learned abilities' trigger bits — event systems test one int, then index. */
    private int passiveTriggerMask;
    /** Cached OR of learned abilities' XP-source kinds; rebuilt with the trigger mask. */
    private int xpSourceMask;
    private int definitionsGeneration = -1;
    private int modifierGeneration = -1;

    /** Whether the cache needs rebuilding for this (definitions, modifier) generation pair. */
    public boolean isStale(int definitionsGeneration, int modifierGeneration)
    {
        return this.definitionsGeneration != definitionsGeneration || this.modifierGeneration != modifierGeneration;
    }

    /** Forces the next read to rebuild — call when the slot set changes. */
    public void invalidate()
    {
        definitionsGeneration = -1;
    }

    /**
     * The program the slot actually runs — the learner's modifier VARIANT when granted modifiers
     * target the ability, otherwise the base. Null when the definition is missing or the slot is out
     * of range. One array index on the hot path once resolved.
     */
    public AbilityProgram program(String[] ids, ModifierLedger ledger, int slot, int definitionsGeneration)
    {
        ensure(ids, ledger, definitionsGeneration);
        return slot >= 0 && slot < programs.length ? programs[slot] : null;
    }

    /** The cached program with no rebuild — for passes that already ensured the cache is current. */
    public AbilityProgram programAt(int slot)
    {
        return programs != null && slot >= 0 && slot < programs.length ? programs[slot] : null;
    }

    /** One-int gate for trigger event systems; lazily rebuilt per generation pair. */
    public int passiveTriggerMask(String[] ids, ModifierLedger ledger, int definitionsGeneration)
    {
        ensure(ids, ledger, definitionsGeneration);
        return passiveTriggerMask;
    }

    /** One-int gate for the ExperienceSystems; rebuilt alongside {@link #passiveTriggerMask}. */
    public int xpSourceMask(String[] ids, ModifierLedger ledger, int definitionsGeneration)
    {
        ensure(ids, ledger, definitionsGeneration);
        return xpSourceMask;
    }

    /** Resolves every slot's variant program and both masks in one pass, when stale. */
    public void ensure(String[] ids, ModifierLedger ledger, int definitionsGeneration)
    {
        int ledgerGeneration = ledger != null ? ledger.modifierGeneration() : 0;
        if (programs != null && programs.length == ids.length && !isStale(definitionsGeneration, ledgerGeneration)) return;

        AbilityProgram[] cache = programs;
        if (cache == null || cache.length != ids.length) cache = new AbilityProgram[ids.length];

        int triggers = 0;
        int xp = 0;
        for (int slot = 0; slot < ids.length; slot++)
        {
            // Variant-aware: triggers fired off the mask must see the same modified program a
            // manual cast would (shared global variant cache; cheap on hit).
            AbilityProgram program = AbilityDefinitions.variantFor(ledger, ids[slot]);
            cache[slot] = program;
            if (program != null)
            {
                triggers |= program.triggerMask;
                xp |= program.xpSourceMask;
            }
        }
        programs = cache;
        passiveTriggerMask = triggers;
        xpSourceMask = xp;
        this.definitionsGeneration = definitionsGeneration;
        this.modifierGeneration = ledgerGeneration;
    }
}
