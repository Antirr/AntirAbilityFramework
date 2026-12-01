package me.antir.abilityframework.builtin.ability3.component.book;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.ModifierLedger;

import java.util.Arrays;
import java.util.LinkedHashMap;

/**
 * WHICH modifiers (talents, titles, socketed upgrades) an entity has been granted — the grant
 * ledger, and nothing else.
 *
 * <p>A grant is one {@code (modifier id, source)} pair. A modifier is ACTIVE while ANY source still
 * grants it, so a trait and a title granting the same talent never tear each other down, and a
 * Stackable talent granted repeatedly compounds one entry per grant.
 *
 * <p>Standalone and usually ABSENT: an entity that has never been granted a modifier runs every
 * ability's base program, which is exactly what an empty ledger resolves to. Reading through
 * {@link AbilityBooks} folds that absence in, so no caller distinguishes "no component" from "no
 * grants".
 *
 * <p>Deliberately NOT holding the resolved per-slot programs. Those are a cache keyed by SLOT and
 * sized against the id table, so they belong with {@link AbilitySlots} — see {@link SlotPrograms}.
 * Keeping them apart is what lets this component stay absent for the overwhelming majority of
 * entities: an NPC with no talents still runs programs, and would otherwise have to carry an empty
 * ledger forever just to own their cache.
 */
public final class AbilityModifiers implements Component<EntityStore>, ModifierLedger
{
    public static final BuilderCodec<AbilityModifiers> CODEC;

    private static final String[] NO_STRINGS = new String[0];

    // One entry per (modifier id, source) pair, parallel arrays. Not id-keyed via IdRows like the
    // other split components: a modifier legitimately appears MANY times here (once per granting
    // source, and repeatedly for a Stackable talent), so there is no one row per id to key on.
    private String[] modifiers = NO_STRINGS;
    private String[] sources = NO_STRINGS;
    /**
     * The player's per-modifier OFF switch: ids listed here are granted but switched off (default =
     * everything enabled, so this stays empty for almost every save). Independent of grants —
     * toggling never touches ref-counted sources, and a disabled id that loses its last grant just
     * sits inert here until re-granted.
     */
    private String[] disabled = NO_STRINGS;

    private transient String[] activeModifiers;
    /** Bumped on every grant change; the per-slot variant cache keys off it. */
    private transient int modifierGeneration;

    public static ComponentType<EntityStore, AbilityModifiers> getComponentType() {
        return AbilitiesModule.abilityModifiersType();
    }

    // ======================== reads ========================

    @Override
    public String[] modifiers()
    {
        String[] active = activeModifiers;
        if (active == null)
        {
            LinkedHashMap<String, String> distinct = new LinkedHashMap<>();
            for (String id : modifiers)
                distinct.putIfAbsent(id, id);

            active = distinct.values().toArray(NO_STRINGS);
            activeModifiers = active;
        }
        return active;
    }

    @Override
    public int modifierGeneration() {
        return modifierGeneration;
    }

    public boolean isModifierActive(String modifierId)
    {
        for (String id : modifiers)
            if (id.equalsIgnoreCase(modifierId)) return true;

        return false;
    }

    /** Total grants of a modifier across every source — its stack count (0 if inactive, 1 for a binary talent). */
    public int modifierStacks(String modifierId)
    {
        int count = 0;
        for (String id : modifiers)
            if (id.equalsIgnoreCase(modifierId)) count++;

        return count;
    }

    @Override
    public String[] modifiersScopedTo(String abilityId)
    {
        String scope = ModifierLedger.scopedSource(abilityId);
        LinkedHashMap<String, String> distinct = null;
        for (int i = 0; i < modifiers.length; i++)
        {
            if (sources[i].equalsIgnoreCase(scope))
            {
                if (distinct == null) distinct = new LinkedHashMap<>();
                distinct.putIfAbsent(modifiers[i], modifiers[i]);
            }
        }
        return distinct == null ? NO_STRINGS : distinct.values().toArray(NO_STRINGS);
    }

    @Override
    public boolean isModifierScopedOnly(String modifierId)
    {
        boolean any = false;
        for (int i = 0; i < modifiers.length; i++)
        {
            if (modifiers[i].equalsIgnoreCase(modifierId))
            {
                any = true;
                if (!sources[i].regionMatches(true, 0, ModifierLedger.ABILITY_SCOPE_PREFIX, 0,
                    ModifierLedger.ABILITY_SCOPE_PREFIX.length())) return false;
            }
        }
        return any;
    }

    @Override
    public boolean isModifierEnabled(String modifierId)
    {
        for (String id : disabled)
            if (id.equalsIgnoreCase(modifierId)) return false;

        return true;
    }

    // ======================== grants ========================

    /** Player-sourced grant. @return false if already active from ANY source. */
    public boolean learnModifier(String modifierId)
    {
        if (isModifierActive(modifierId)) return false;
        addGrant(modifierId, ModifierLedger.PLAYER_SOURCE);
        return true;
    }

    /**
     * Grants under a source key ("trait:Six_Eyes", "title:VitalityMaster"). The modifier is active
     * while at least one source grants it. @return false if this source already granted it.
     */
    public boolean learnModifier(String modifierId, String source)
    {
        if (grantIndex(modifierId, source) >= 0) return false;
        addGrant(modifierId, source);
        return true;
    }

    /** Removes EVERY grant of the modifier regardless of source (dev/admin override). */
    public boolean unlearnModifier(String modifierId)
    {
        boolean removed = false;
        for (int i = modifiers.length - 1; i >= 0; i--)
        {
            if (modifiers[i].equalsIgnoreCase(modifierId))
            {
                removeGrant(i);
                removed = true;
            }
        }
        return removed;
    }

    /** Removes one source's grant; the modifier stays active while other sources remain. */
    public boolean unlearnModifier(String modifierId, String source)
    {
        int index = grantIndex(modifierId, source);
        if (index < 0) return false;
        removeGrant(index);
        return true;
    }

    /**
     * Appends a stacking grant. Unlike {@link #learnModifier(String, String)} this does NOT
     * de-duplicate, so a Stackable talent can be granted repeatedly and each entry compounds
     * (listeners scale their deltas by {@link #modifierStacks}). Pair with
     * {@link #removeModifierStack}.
     */
    public void addModifierStack(String modifierId, String source)
    {
        addGrant(modifierId, source);
    }

    /** Removes one (id, source) stacking grant; the talent's remaining stacks survive. @return false if none matched. */
    public boolean removeModifierStack(String modifierId, String source)
    {
        int index = grantIndex(modifierId, source);
        if (index < 0) return false;
        removeGrant(index);
        return true;
    }

    /** Flips the per-modifier switch; invalidates the variant cache on change. @return false if already in that state. */
    public boolean setModifierEnabled(String modifierId, boolean value)
    {
        if (value)
        {
            for (int i = 0; i < disabled.length; i++)
            {
                if (disabled[i].equalsIgnoreCase(modifierId))
                {
                    disabled = removeAt(disabled, i);
                    changed();
                    return true;
                }
            }
            return false;
        }
        if (!isModifierEnabled(modifierId)) return false;
        disabled = Arrays.copyOf(disabled, disabled.length + 1);
        disabled[disabled.length - 1] = modifierId;
        changed();
        return true;
    }

    /** Drops every grant scoped to the ability — the modifier half of unlearning it. */
    public void forget(String abilityId)
    {
        String scope = ModifierLedger.scopedSource(abilityId);
        for (int i = modifiers.length - 1; i >= 0; i--)
            if (sources[i].equalsIgnoreCase(scope)) removeGrant(i);
    }

    public boolean isEmpty() {
        return modifiers.length == 0 && disabled.length == 0;
    }

    // ======================== internals ========================

    /** The row holding this exact (id, source) grant, or -1. */
    private int grantIndex(String modifierId, String source)
    {
        for (int i = 0; i < modifiers.length; i++)
            if (modifiers[i].equalsIgnoreCase(modifierId) && sources[i].equalsIgnoreCase(source)) return i;

        return -1;
    }

    private void addGrant(String modifierId, String source)
    {
        modifiers = Arrays.copyOf(modifiers, modifiers.length + 1);
        modifiers[modifiers.length - 1] = modifierId;
        sources = Arrays.copyOf(sources, sources.length + 1);
        sources[sources.length - 1] = source;
        changed();
    }

    private void removeGrant(int index)
    {
        modifiers = removeAt(modifiers, index);
        sources = removeAt(sources, index);
        changed();
    }

    private void changed()
    {
        activeModifiers = null;
        modifierGeneration++;
    }

    private static String[] removeAt(String[] column, int index)
    {
        String[] next = new String[column.length - 1];
        for (int i = 0, j = 0; i < column.length; i++)
        {
            if (i != index) next[j++] = column[i];
        }
        return next;
    }

    /** Post-decode fixup: pre-sources saves carry grants without provenance; attribute them to the player. */
    private void normalize()
    {
        if (modifiers == null) modifiers = NO_STRINGS;
        if (sources == null || sources.length != modifiers.length)
        {
            String[] next = new String[modifiers.length];
            Arrays.fill(next, ModifierLedger.PLAYER_SOURCE);
            if (sources != null) System.arraycopy(sources, 0, next, 0, Math.min(sources.length, modifiers.length));
            sources = next;
        }
        if (disabled == null) disabled = NO_STRINGS;
        changed();
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityModifiers copy = new AbilityModifiers();
        copy.modifiers = modifiers.clone();
        copy.sources = sources.clone();
        copy.disabled = disabled.clone();
        copy.changed();
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(AbilityModifiers.class, AbilityModifiers::new)
            .append(new KeyedCodec<>("Modifiers", Codec.STRING_ARRAY), (c, v) -> c.modifiers = v, c -> c.modifiers)
            .documentation("Talent/modifier grants, one id per (id, source) pair; variants recompile on load.").add()
            .append(new KeyedCodec<>("Sources", Codec.STRING_ARRAY), (c, v) -> c.sources = v, c -> c.sources)
            .documentation("Grant provenance parallel to Modifiers (\"trait:X\", \"title:Y\", \"player\"); a short array backfills \"player\".").add()
            .append(new KeyedCodec<>("Disabled", Codec.STRING_ARRAY), (c, v) -> c.disabled = v, c -> c.disabled)
            .documentation("Modifier ids the player switched OFF (granted but inactive); absent = everything enabled.").add()
            .afterDecode(AbilityModifiers::normalize)
            .build();
    }
}
