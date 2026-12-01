package me.antir.abilityframework.builtin.ability3.component.book;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

/**
 * The player's own per-ability on/off switch, stored as the set of ids that are switched OFF.
 *
 * <p>Stored as the DISABLED set rather than the enabled one because the default is on: an entity
 * that has never switched anything off does not carry this component at all, and the castability
 * check short-circuits on its absence. The old {@code enabled[]} column was an int per slot on
 * every book on the server — including every NPC's — to record a bit that is almost always the
 * same value, which is the same waste the book already interned its empty arrays to avoid.
 *
 * <p>This carries ONLY the player's toggle. The two lock bits that used to share that column
 * ({@code FLAG_SOURCE_LOCKED}, {@code FLAG_STATE_LOCKED}) were documented as derived caches and
 * are now computed at their source — {@code SlotLocks} and {@link AbilityStates} respectively.
 */
public final class AbilityToggles implements Component<EntityStore>
{
    public static final BuilderCodec<AbilityToggles> CODEC;

    private final IdRows disabled = new IdRows();

    public static ComponentType<EntityStore, AbilityToggles> getComponentType() {
        return AbilitiesModule.abilityTogglesType();
    }

    /** Whether the player has left this ability switched on (the default). */
    public boolean isEnabled(String abilityId) {
        return disabled.rowOf(abilityId) < 0;
    }

    /** @return whether the switch actually changed */
    public boolean setEnabled(String abilityId, boolean value)
    {
        if (value) return disabled.removeRow(abilityId) >= 0;
        if (disabled.rowOf(abilityId) >= 0) return false;
        disabled.ensureRow(abilityId);
        return true;
    }

    /** The ids currently switched off, for inspect/debug surfaces. */
    public String[] disabledIds() {
        return disabled.ids();
    }

    /** Drops the ability's record (unlearn), so relearning it comes back switched on. */
    public void forget(String abilityId)
    {
        disabled.removeRow(abilityId);
    }

    /** True when nothing is switched off — the component may be removed from the entity. */
    public boolean isEmpty() {
        return disabled.size() == 0;
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityToggles copy = new AbilityToggles();
        copy.disabled.load(disabled);
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(AbilityToggles.class, AbilityToggles::new)
            .append(new KeyedCodec<>("Disabled", Codec.STRING_ARRAY),
                (c, v) -> c.disabled.setIds(v), c -> c.disabled.ids())
            .documentation("Ability ids the player switched OFF; absent means everything is enabled.").add()
            .build();
    }
}
