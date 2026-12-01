package me.antir.abilityframework.builtin.ability3.component.resource;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.systems.combat.CombatContributionSystem;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Store-level ledger of "who damaged whom" for combat participation rewards.
 *
 * <p>Keyed by <b>victim UUID</b>; each ledger accumulates per-contributor damage and remembers the
 * last hit (the killing-blow candidate). A resource rather than a per-entity component so the
 * damage path never does a structural component add mid-event (which would risk the documented
 * CommandBuffer double-add hazard) — {@link CombatContributionSystem}
 * just calls {@link #record}.
 *
 * <p>Consumers (e.g. SwordTaleOnline's reward system) call {@link #take} in their death handler to
 * atomically read-and-clear a victim's ledger, then distribute XP/items to each {@link Contribution}
 * (with a bonus for {@link Ledger#lastHit}). Bounded to the most recent {@value #MAX_VICTIMS} victims
 * so ledgers for entities that despawn without a settle age out instead of leaking.
 *
 * <p>World-thread only (accessed from damage/death systems); not synchronized.
 */
public final class CombatContributionRegistry implements Resource<EntityStore>
{
    private static final int MAX_VICTIMS = 512;

    /** One contributor's running tally against a single victim. */
    public static final class Contribution
    {
        /** The contributor entity. Validate {@link Ref#isValid()} before use — it may have despawned. */
        public final Ref<EntityStore> ref;
        public float damage;

        Contribution(@Nonnull Ref<EntityStore> ref) { this.ref = ref; }
    }

    /** All contributors against one victim, plus the last-hit contributor. */
    public static final class Ledger
    {
        /** Insertion-ordered so ties in downstream logic resolve to first-to-hit. */
        public final LinkedHashMap<UUID, Contribution> contributors = new LinkedHashMap<>();
        /** UUID of the contributor whose hit landed most recently (killing-blow candidate). */
        @Nullable public UUID lastHit;

        /** Convenience: the last-hit contribution, or {@code null}. */
        @Nullable
        public Contribution lastHitContribution() {
            return lastHit != null ? contributors.get(lastHit) : null;
        }
    }

    private final LinkedHashMap<UUID, Ledger> byVictim = new LinkedHashMap<>(64, 0.75f, false)
    {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Ledger> eldest) {
            return size() > MAX_VICTIMS;
        }
    };

    public static ResourceType<EntityStore, CombatContributionRegistry> getResourceType() {
        return AbilitiesModule.combatContributionRegistryType();
    }

    /** Adds {@code damage} from {@code contributor} against {@code victim}, and marks it the last hit. */
    public void record(@Nonnull UUID victim, @Nonnull UUID contributor, @Nonnull Ref<EntityStore> contributorRef, float damage)
    {
        Ledger ledger = byVictim.computeIfAbsent(victim, k -> new Ledger());
        Contribution c = ledger.contributors.get(contributor);
        if (c == null)
        {
            c = new Contribution(contributorRef);
            ledger.contributors.put(contributor, c);
        }
        c.damage += damage;
        ledger.lastHit = contributor;
    }

    /** Removes and returns a victim's ledger (call once, on death), or {@code null} if it had none. */
    @Nullable
    public Ledger take(@Nonnull UUID victim) {
        return byVictim.remove(victim);
    }

    /** Discards a victim's ledger without reading it (e.g. despawn without a reward settle). */
    public void remove(@Nonnull UUID victim) {
        byVictim.remove(victim);
    }

    @Override
    public Resource<EntityStore> clone() {
        return new CombatContributionRegistry();
    }
}
