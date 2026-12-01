package me.antir.abilityframework.builtin.ability3.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;

import java.util.ArrayList;
import java.util.List;

/**
 * The REQUIREMENTS side of the unlock layer (the flags side lives on {@code AbilityStates}): the
 * per-entity set of gated, not-yet-unlocked states still to satisfy. The unlock system
 * <i>checks</i> these and, on success, sets the matching one-shot flag on AbilityStates and
 * <i>drains</i> the entry; when the set empties the component is removed and the entity stops
 * being polled.
 *
 * <p>Each {@link Pending} references the program's shared, linked {@code UnlockRequirement[]}
 * (no per-entity copy). The component is a <b>transient working set</b>: it isn't persisted (the
 * <i>flags</i> persist on AbilityStates), and is re-seeded from (flags + asset) on load.
 */
public class AbilityUnlocks implements Component<EntityStore>
{
    /** One gated, not-yet-unlocked state: the requirements that must all be met to unlock it. */
    public static final class Pending
    {
        public final String abilityId;
        public final int stateIndex;
        public final UnlockRequirement[] requirements;

        public Pending(String abilityId, int stateIndex, UnlockRequirement[] requirements)
        {
            this.abilityId = abilityId;
            this.stateIndex = stateIndex;
            this.requirements = requirements;
        }
    }

    private final List<Pending> pending = new ArrayList<>(0);

    public static ComponentType<EntityStore, AbilityUnlocks> getComponentType() {
        return AbilitiesModule.abilityUnlocksType();
    }

    /** The live pending list — the unlock system iterates and drains it in place. */
    public List<Pending> pending() {
        return pending;
    }

    public boolean isEmpty() {
        return pending.isEmpty();
    }

    public void add(String abilityId, int stateIndex, UnlockRequirement[] requirements)
    {
        pending.add(new Pending(abilityId, stateIndex, requirements));
    }

    /** Drops every pending entry for an ability (on unlearn, or once it is fully unlocked). */
    public void removeAbility(String abilityId)
    {
        pending.removeIf(entry -> entry.abilityId.equalsIgnoreCase(abilityId));
    }

    public boolean hasAbility(String abilityId)
    {
        for (Pending entry : pending)
            if (entry.abilityId.equalsIgnoreCase(abilityId)) return true;
        return false;
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityUnlocks copy = new AbilityUnlocks();
        copy.pending.addAll(pending); // Pending is immutable — sharing references is safe
        return copy;
    }
}
