package me.antir.abilityframework.builtin.ability3.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.systems.combat.CombatContributionSystem;

/**
 * Marker: this entity's damage counts toward combat participation, and it may receive
 * participation rewards. Present on players (added by the consuming plugin, e.g.
 * SwordTaleOnline) and on player-owned summons (added automatically by
 * {@link me.antir.abilityframework.builtin.ability3.systems.SummonXpEligibleSystem}).
 *
 * <p>{@link CombatContributionSystem} only records an
 * attacker into a victim's contribution ledger if the attacker carries this marker — so
 * environmental damage, unowned mobs, and mob-vs-mob hits never pollute the ledger.
 *
 * <p>Transient (not persisted); re-added each session by the systems/plugins above.
 */
public final class CombatXpEligible implements Component<EntityStore>
{
    public static ComponentType<EntityStore, CombatXpEligible> getComponentType() {
        return AbilitiesModule.combatXpEligibleType();
    }

    @Override
    public Component<EntityStore> clone() {
        return new CombatXpEligible();
    }
}
