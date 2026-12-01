package me.antir.abilityframework.builtin.ability3.systems.combat;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.dependency.SystemGroupDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.systems.FoldDamageModifiersSystem;
import me.antir.abilityframework.builtin.ability3.component.resource.CombatContributionRegistry;
import me.antir.abilityframework.builtin.ability3.component.CombatXpEligible;

import javax.annotation.Nonnull;
import java.util.Set;

/**
 * Records combat participation: every time an XP-eligible entity deals finalized damage, the
 * amount is banked against the victim in the {@link CombatContributionRegistry}. Consumers read
 * that ledger on death to split rewards among all participants (with a killing-blow bonus).
 *
 * <p>Only attackers carrying {@link CombatXpEligible} are recorded (players, player summons), so
 * environmental and mob-vs-mob damage never enters the ledger. Both victim and attacker must have a
 * {@link UUIDComponent} (all players/NPCs do).
 *
 * <p>Ordering mirrors {@link ExperienceSystems.FromDealtDamage}: AFTER {@link FoldDamageModifiersSystem} (final
 * amount) and BEFORE {@link DamageSystems.ApplyDamage} (records the fatal hit before death, so the
 * killing blow is captured as {@code lastHit}).
 */
public final class CombatContributionSystem extends DamageEventSystem
{
    private Set<Dependency<EntityStore>> dependencies;

    @Override
    public Query<EntityStore> getQuery() {
        return Query.any();
    }

    @Override
    public Set<Dependency<EntityStore>> getDependencies()
    {
        if (dependencies == null)
        {
            dependencies = Set.of(
                new SystemGroupDependency<>(Order.AFTER, DamageModule.get().getGatherDamageGroup()),
                new SystemGroupDependency<>(Order.AFTER, DamageModule.get().getFilterDamageGroup()),
                new SystemDependency<>(Order.AFTER, FoldDamageModifiersSystem.class),
                new SystemDependency<>(Order.BEFORE, DamageSystems.ApplyDamage.class));
        }
        return dependencies;
    }

    @Override
    public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
    {
        if (damage.isCancelled()) return;
        float amount = damage.getAmount();
        if (amount <= 0f) return;

        if (!(damage.getSource() instanceof Damage.EntitySource source)) return;
        Ref<EntityStore> attacker = source.getRef();
        if (!attacker.isValid()) return;
        if (store.getComponent(attacker, CombatXpEligible.getComponentType()) == null) return;

        Ref<EntityStore> victim = archetypeChunk.getReferenceTo(entityIdx);
        if (attacker.getIndex() == victim.getIndex()) return; // ignore self-damage

        UUIDComponent victimUuid = store.getComponent(victim, UUIDComponent.getComponentType());
        UUIDComponent attackerUuid = store.getComponent(attacker, UUIDComponent.getComponentType());
        if (victimUuid == null || attackerUuid == null) return;

        CombatContributionRegistry registry = store.getResource(CombatContributionRegistry.getResourceType());
        registry.record(victimUuid.getUuid(), attackerUuid.getUuid(), attacker, amount);
    }
}
