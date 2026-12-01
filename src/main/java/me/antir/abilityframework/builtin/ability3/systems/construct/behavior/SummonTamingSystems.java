package me.antir.abilityframework.builtin.ability3.systems.construct.behavior;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTaming;
import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.construct.SummonCommands;
import me.antir.abilityframework.builtin.ability3.component.construct.TameData;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Taming-by-killing-blow (Conquer, and the one-shot case of Subdue): when the OWNER deals
 * the fatal hit to their own untamed Conquer/Subdue summon, the summonable is marked tamed
 * on the owner ({@link TameData} record in {@link AbilityData}), so the NEXT summon of it
 * spawns allied. Rides the
 * damage event (pre-application, predicted-fatal — same approach as the OnKill trigger), so
 * it fires the instant the lethal blow lands rather than after death. Below-threshold
 * capture-alive (the normal Subdue path) is the separate CaptureSummon action.
 */
public final class SummonTamingSystems
{
    private SummonTamingSystems() {}

    /** Owner lands the killing blow on their untamed Conquer/Subdue summon → tame it. */
    public static class KillTamingSystem extends DamageEventSystem
    {
        @Override
        public Query<EntityStore> getQuery() {
            // Only summons carry SummonTaming, so this fires solely on their damage events.
            return SummonTaming.getComponentType();
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled() || damage.getAmount() <= 0.0f) return;

            SummonTaming taming = archetypeChunk.getComponent(entityIdx, SummonTaming.getComponentType());
            if (taming == null || taming.tamed || !taming.tamesOnDeath()) return;

            Ref<EntityStore> victim = archetypeChunk.getReferenceTo(entityIdx);
            Ref<EntityStore> attacker = damage.getSource() instanceof Damage.EntitySource source ? source.getRef() : null;
            if (attacker == null || !attacker.isValid()) return;

            // Only the owner's blow tames; and only the killing one.
            Construct tag = store.getComponent(victim, Construct.getComponentType());
            if (tag == null) return;
            UUIDComponent attackerUuid = store.getComponent(attacker, UUIDComponent.getComponentType());
            if (attackerUuid == null || !tag.isOwnedBy(attackerUuid.getUuid())) return;
            if (!isPredictedFatal(store, victim, damage)) return;

            AbilityData attackerData = PendingComponents.ensure(store, commandBuffer, attacker, AbilityData.getComponentType());
            String tamingType = taming.capturesAlive() ? TameData.TYPE_SUBDUE : TameData.TYPE_CONQUER;
            if (TameData.markTamed(attackerData, tag.abilityId, tamingType))
            {
                taming.tamed = true;
                PlayerRef player = commandBuffer.getComponent(attacker, PlayerRef.getComponentType());
                if (player != null)
                    player.sendMessage(Message.raw("Tamed " + tag.abilityId + " — your next summon of it will fight at your side."));
            }
        }

        private static boolean isPredictedFatal(Store<EntityStore> store, Ref<EntityStore> victim, Damage damage)
        {
            EntityStatMap stats = store.getComponent(victim, EntityStatMap.getComponentType());
            if (stats == null) return false;
            EntityStatValue health = stats.get(DefaultEntityStatTypes.getHealth());
            return health != null && health.get() - damage.getAmount() <= 0.0f;
        }
    }

    /**
     * Owner→pet damage immunity: a TAMED summon cannot be hurt by the player who owns it. Runs in
     * the FilterDamage group (like the engine's own {@code NPCDamageSystems.FilterDamageSystem}) so
     * it cancels BEFORE the hit lands — which also means the pet never registers the owner as an
     * attacker, so it never retaliates. Untamed Conquer/Subdue summons are deliberately NOT
     * protected: the owner's blows are exactly how they get tamed ({@link KillTamingSystem}).
     */
    public static class DamageGuardSystem extends DamageEventSystem
    {
        @Nullable
        @Override
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getFilterDamageGroup();
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(SummonTaming.getComponentType());
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled()) return;

            SummonTaming taming = archetypeChunk.getComponent(entityIdx, SummonTaming.getComponentType());
            if (taming == null || !taming.tamed) return; // untamed summons take owner damage (it tames them)

            if (!(damage.getSource() instanceof Damage.EntitySource source)) return;
            Ref<EntityStore> attacker = source.getRef();
            if (attacker == null || !attacker.isValid()) return;

            Ref<EntityStore> victim = archetypeChunk.getReferenceTo(entityIdx);
            Construct tag = store.getComponent(victim, Construct.getComponentType());
            if (tag == null || tag.ownerUuid == null) return;

            UUIDComponent attackerUuid = store.getComponent(attacker, UUIDComponent.getComponentType());
            if (attackerUuid != null && tag.isOwnedBy(attackerUuid.getUuid()))
                damage.setCancelled(true);
        }
    }

    /**
     * Defend-the-summoner: when an entity carrying ability state ({@link AbilitySlots} +
     * {@link AbilityData}) is hit and a summonable's {@link TameData} instance says it
     * {@link TameData#defendOwner defends its owner}, every LIVE summon of that kind aggros the
     * attacker. The persistent, per-relationship sibling of assist mode ({@code SummonSystems.CommandSystem},
     * which reads the per-instance {@code SummonTaming.assist} flag a CommandSummon toggles) — this
     * one is configured on the owner's tame data and holds across resummons/relogs. Bails before
     * touching the tracker unless the victim actually carries taming data.
     */
    public static class DefendOwnerSystem extends DamageEventSystem
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(AbilityData.getComponentType(), AbilitySlots.getComponentType());
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled() || damage.getAmount() <= 0.0f) return;

            AbilityData data = archetypeChunk.getComponent(entityIdx, AbilityData.getComponentType());
            if (data == null || !data.hasExtension(TameData.class)) return;

            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            Ref<EntityStore> attacker = damage.getSource() instanceof Damage.EntitySource source ? source.getRef() : null;
            if (attacker == null || !attacker.isValid() || AbilityContext.sameEntity(attacker, owner)) return;

            SummonTracker tracker = store.getComponent(owner, SummonTracker.getComponentType());
            if (tracker == null) return;
            tracker.forEach(store, summon ->
            {
                if (AbilityContext.sameEntity(summon, attacker)) return; // an untamed taming summon hitting its owner
                Construct tag = commandBuffer.getComponent(summon, Construct.getComponentType());
                TameData tame = tag != null ? TameData.of(data, tag.abilityId) : null;
                if (tame != null && tame.tamed && tame.defendOwner)
                    SummonCommands.directAttack(commandBuffer, summon, attacker);
            });
        }
    }
}
