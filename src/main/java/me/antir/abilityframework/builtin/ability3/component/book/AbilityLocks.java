package me.antir.abilityframework.builtin.ability3.component.book;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.data.Tags;

import java.util.ArrayList;
import java.util.List;

/**
 * WHICH external sources are currently gating an entity's abilities — a domain's policy ("nothing
 * tagged Family=Limitless may be cast in here"), Domain Amplification's own-technique lockout, a
 * stolen ability's lockout on its original owner.
 *
 * <p><b>Session-local.</b> No codec, registered with a plain supplier: the granting constructs are
 * themselves session-scoped, so a lock that outlived a restart would gate an ability with no way
 * left to lift it. A relog is the backstop that guarantees that can never happen.
 *
 * <p><b>Computed, never cached.</b> This holds the GRANTS; whether a given ability is locked is
 * worked out on the spot by {@link #isLocked}. The old design cached the answer as a
 * {@code FLAG_SOURCE_LOCKED} bit on a per-slot column, which meant every route that could change
 * the answer — adding a grant, lifting one, learning an ability, an asset recompile changing an
 * ability's tags — had to remember to run a refresh pass, and a missed one left an ability gated
 * with nothing gating it. The inputs are a handful of grants and one interned tag set, so computing
 * the answer costs less than keeping a stale copy of it.
 *
 * <p>Grants are keyed by SOURCE, one per key, so two overlapping domains never stomp each other and
 * lifting one leaves the other's abilities gated. Locks attach to the ABILITY, never to a loadout
 * slot, so one survives unslotting and re-applies the moment the ability is slotted again.
 */
public final class AbilityLocks implements Component<EntityStore>
{
    private static final String[] NO_IDS = new String[0];

    private final ArrayList<LockGrant> grants = new ArrayList<>(2);

    public static ComponentType<EntityStore, AbilityLocks> getComponentType() {
        return AbilitiesModule.abilityLocksType();
    }

    /**
     * One sourced lock. Selects abilities by tag ({@code Family=Limitless}) and/or by exact id,
     * minus anything carrying an {@code unlessTags} exemption.
     */
    public static final class LockGrant
    {
        public final String source;
        /** Non-empty: only abilities carrying one of these tags are selected (amp lockout, domain families). */
        public final Tags onlyTags;
        /** Non-empty: only these exact ability ids are selected (one stolen ability). */
        public final String[] onlyIds;
        /** Abilities carrying one of these tags are exempt even when selected. */
        public final Tags unlessTags;

        LockGrant(String source, Tags onlyTags, String[] onlyIds, Tags unlessTags)
        {
            this.source = source;
            this.onlyTags = onlyTags != null ? onlyTags : Tags.EMPTY;
            this.onlyIds = onlyIds != null ? onlyIds : NO_IDS;
            this.unlessTags = unlessTags != null ? unlessTags : Tags.EMPTY;
        }

        /** Whether this grant picks the ability at all — both selectors OR together; neither = everything. */
        boolean selects(String abilityId, IntSet tagSet)
        {
            if (onlyIds.length == 0 && onlyTags.isEmpty()) return true;
            for (String id : onlyIds)
                if (id.equalsIgnoreCase(abilityId)) return true;

            return !onlyTags.isEmpty() && onlyTags.containsAny(tagSet);
        }

        /** Whether this grant actually locks the ability (selected and not exempt). */
        boolean locks(String abilityId, IntSet tagSet) {
            return selects(abilityId, tagSet) && !unlessTags.containsAny(tagSet);
        }
    }

    // ======================== the query ========================

    /**
     * Whether any source currently gates the ability. The program supplies its interned tag set;
     * a null program (missing definition) can only be matched by an exact-id grant.
     */
    public boolean isLocked(String abilityId, AbilityProgram program)
    {
        if (grants.isEmpty()) return false;
        IntSet tags = tagsOf(program);
        for (LockGrant grant : grants)
            if (grant.locks(abilityId, tags)) return true;

        return false;
    }

    /**
     * The sources gating this ability right now, for a tooltip ("Locked by Blade Shrine").
     * Empty when unlocked.
     */
    public List<String> lockSourcesFor(String abilityId, AbilityProgram program)
    {
        if (grants.isEmpty()) return List.of();
        IntSet tags = tagsOf(program);
        ArrayList<String> sources = null;
        for (LockGrant grant : grants)
        {
            if (grant.locks(abilityId, tags))
            {
                if (sources == null) sources = new ArrayList<>(1);
                sources.add(grant.source);
            }
        }
        return sources != null ? sources : List.of();
    }

    private static IntSet tagsOf(AbilityProgram program) {
        return program != null ? program.tagSet : IntSets.EMPTY_SET;
    }

    // ======================== grants ========================

    /** Adds (or refreshes) a grant; one per source key, so overlapping domains never stomp. */
    public void addLock(String source, Tags onlyTags, String[] onlyIds, Tags unlessTags)
    {
        dropGrant(source);
        grants.add(new LockGrant(source, onlyTags, onlyIds, unlessTags));
    }

    /** Lifts one source's grant; abilities still held by another source stay gated. */
    public boolean removeLock(String source) {
        return dropGrant(source);
    }

    private boolean dropGrant(String source) {
        return grants.removeIf(grant -> grant.source.equalsIgnoreCase(source));
    }

    public boolean hasLocks() {
        return !grants.isEmpty();
    }

    /** Live grants view for inspect/debug surfaces; empty when none. */
    public List<LockGrant> grants() {
        return grants;
    }

    @Override
    public Component<EntityStore> clone()
    {
        // Session-local, but a clone must not share the list — a copied entity that lifted a lock
        // would otherwise lift it on the original too.
        AbilityLocks copy = new AbilityLocks();
        copy.grants.addAll(grants);
        return copy;
    }
}
