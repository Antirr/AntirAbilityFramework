package me.antir.abilityframework.builtin.ability3.systems.construct.behavior;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.HolderSystem;
import com.hypixel.hytale.component.system.StoreSystem;
import com.hypixel.hytale.server.core.asset.type.attitude.Attitude;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.blackboard.Blackboard;
import com.hypixel.hytale.server.npc.blackboard.view.attitude.AttitudeView;
import com.hypixel.hytale.server.npc.blackboard.view.attitude.IAttitudeProvider;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.component.CombatXpEligible;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.FactionMembership;
import me.antir.abilityframework.builtin.ability3.data.Factions;
import me.antir.abilityframework.builtin.ability3.component.construct.SummonCommands;
import me.antir.abilityframework.builtin.ability3.systems.TriggerSystems;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTaming;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.systems.combat.CombatContributionSystem;

import javax.annotation.Nonnull;
import java.util.UUID;

public class SummonSystems
{
    /**
     * Drives assist mode (CommandSummon "Assist"): on any combat hit, an owner's assisting
     * summons aggro the other party — both when the owner is attacked (→ hit the attacker) and
     * when the owner attacks (→ pile onto their victim). Rides the damage event like
     * {@link TriggerSystems.OnDamageDealt}; cheap because it
     * bails immediately unless one side actually owns summons.
     */
    public static final class CommandSystem extends DamageEventSystem
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled() || damage.getAmount() <= 0.0f) return;
            Ref<EntityStore> victim = archetypeChunk.getReferenceTo(entityIdx);
            Ref<EntityStore> attacker = damage.getSource() instanceof Damage.EntitySource source ? source.getRef() : null;
            if (attacker == null || !attacker.isValid() || AbilityContext.sameEntity(attacker, victim)) return;

            // Owner attacked → their summons turn on the attacker.
            directAssisting(store, commandBuffer, victim, attacker);
            // Owner attacking → their summons pile onto the victim.
            directAssisting(store, commandBuffer, attacker, victim);
        }

        private static void directAssisting(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, Ref<EntityStore> enemy)
        {
            SummonTracker tracker = store.getComponent(owner, SummonTracker.getComponentType());
            if (tracker == null) return;
            tracker.forEach(store, summon ->
            {
                SummonTaming taming = commandBuffer.getComponent(summon, AbilitiesModule.summonTamingType());
                if (taming != null && taming.assist) SummonCommands.directAttack(commandBuffer, summon, enemy);
            });
        }
    }

    /**
     * Registers ONE per-query attitude lens on the world's {@link AttitudeView}, replacing the old
     * {@code WorldSupport.overrideAttitude} the spawner used to stamp on each summon. That override
     * lived in per-NPC memory and EXPIRED ({@code lifetime + 5s}); once it lapsed the role's default
     * attitude reasserted and a loyal pet turned on its owner. Computing the attitude on demand
     * instead means there is no stored state to expire — a tamed summon stays friendly for as long
     * as it lives.
     *
     * <p>The provider is non-destructive (mutates nothing) and non-interfering: it returns {@code null}
     * to fall through to the next provider whenever the owner/sibling lens has no opinion, so engine
     * overrides, reputation, and role defaults all still apply. Attitude is NPC-side only (it drives
     * the NPC's own target selection), so this never restrains what a player may attack.
     *
     * <p>Sits at {@link #PRIORITY} in the chain (engine uses override=0, reputation=100, role
     * AttitudeMap=200, default=MAX; lower runs first): after explicit overrides and reputation, but
     * ahead of the role's blanket default. Faction + flocks (M5) slot in alongside the ownership rules
     * in {@link #resolve}.
     */
    public static final class AttitudeSystem extends StoreSystem<EntityStore>
    {
        private static final int PRIORITY = 150;

        @Override
        public void onSystemAddedToStore(@Nonnull Store<EntityStore> store)
        {
            ResourceType<EntityStore, Blackboard> blackboardType = Blackboard.getResourceType();
            Blackboard blackboard = store.getResource(blackboardType);
            AttitudeView view = blackboard.getView(AttitudeView.class, 0L);
            IAttitudeProvider provider = AttitudeSystem::resolve;
            view.registerProvider(PRIORITY, provider);
        }

        @Override
        public void onSystemRemovedFromStore(@Nonnull Store<EntityStore> store) {}

        /**
         * {@code ref} is the NPC forming an opinion; {@code target} is who it is sizing up. The second
         * arg is the asker's role index (unused here — we key off components). Only owned summons (those
         * carrying a {@link Construct}) get an opinion here; everything else returns {@code null} and
         * falls through.
         */
        private static Attitude resolve(@Nonnull Ref<EntityStore> ref, int selfRoleIndex, @Nonnull Ref<EntityStore> target, @Nonnull ComponentAccessor<EntityStore> accessor)
        {
            Construct selfTag = accessor.getComponent(ref, Construct.getComponentType());

            // --- Ownership lens (owned summons only) ------------------------------------------------
            if (selfTag != null && selfTag.ownerUuid != null)
            {
                SummonTaming taming = accessor.getComponent(ref, SummonTaming.getComponentType());
                // Untamed Conquer/Subdue summons start hostile to their owner; everything else is allied.
                boolean alliedToOwner = taming == null || taming.tamed;

                // Toward the owner: tamed → fight for them, untamed → fight them until subdued.
                UUID targetUuid = uuidOf(accessor, target);
                if (targetUuid != null && selfTag.isOwnedBy(targetUuid))
                    return alliedToOwner ? Attitude.FRIENDLY : Attitude.HOSTILE;

                // Toward a sibling summon of the same owner: allied pets never fight each other.
                if (alliedToOwner)
                {
                    Construct targetTag = accessor.getComponent(target, Construct.getComponentType());
                    if (targetTag != null && selfTag.ownerUuid.equals(targetTag.ownerUuid))
                        return Attitude.FRIENDLY;
                }
            }

            // --- Faction lens (any factioned NPC; summons inherit their owner's faction) ------------
            FactionMembership selfFaction = factionOf(accessor, ref, selfTag);
            if (selfFaction != null)
            {
                FactionMembership targetFaction = factionOf(accessor, target, null);
                if (targetFaction != null)
                {
                    // Flock-mates and faction-mates never aggro each other.
                    if (selfFaction.sameFlock(targetFaction) || selfFaction.sameFaction(targetFaction))
                        return Attitude.FRIENDLY;
                    // Otherwise an explicit cross-faction relation, if one is declared.
                    if (selfFaction.hasFaction() && targetFaction.hasFaction())
                    {
                        return Factions.relation(selfFaction.factionId, targetFaction.factionId);
                    }
                }
            }

            return null; // no opinion → fall through to reputation / role default
        }

        /**
         * The faction an entity fights under: its own {@link FactionMembership}, or — for an owned summon
         * carrying none of its own — its owner's (so a player's whole menagerie shares their side).
         * Returns null when neither carries a faction.
         */
        private static FactionMembership factionOf(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, Construct tag)
        {
            FactionMembership own = accessor.getComponent(entity, FactionMembership.getComponentType());
            if (own != null && (own.hasFaction() || own.hasFlock())) return own;

            if (tag == null) tag = accessor.getComponent(entity, Construct.getComponentType());
            if (tag != null && tag.ownerUuid != null)
            {
                Ref<EntityStore> owner = accessor.getExternalData().getRefFromUUID(tag.ownerUuid);
                if (owner != null && owner.isValid())
                {
                    FactionMembership ownerFaction = accessor.getComponent(owner, FactionMembership.getComponentType());
                    if (ownerFaction != null && (ownerFaction.hasFaction() || ownerFaction.hasFlock())) return ownerFaction;
                }
            }
            return own; // may be null
        }

        private static UUID uuidOf(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> ref)
        {
            UUIDComponent uuid = accessor.getComponent(ref, UUIDComponent.getComponentType());
            return uuid != null ? uuid.getUuid() : null;
        }
    }

    /**
     * Marks owned summons as {@link CombatXpEligible} the moment they gain a {@link SummonTracker}, so a
     * player's summoned constructs/NPCs participate in the combat-contribution ledger and can be rewarded
     * (levelled) for damage they deal — see {@link CombatContributionSystem}.
     *
     * <p>Players themselves are marked eligible by the consuming plugin (e.g. SwordTaleOnline on join);
     * this system covers only the summon side.
     */
    public static final class CombatExpContributer extends HolderSystem<EntityStore>
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return SummonTracker.getComponentType();
        }

        @Override
        public void onEntityAdd(@Nonnull Holder<EntityStore> holder, @Nonnull AddReason addReason, @Nonnull Store<EntityStore> store)
        {
            if (holder.getComponent(CombatXpEligible.getComponentType()) != null) return;
            holder.addComponent(CombatXpEligible.getComponentType(), new CombatXpEligible());
        }

        @Override
        public void onEntityRemoved(@Nonnull Holder<EntityStore> holder, @Nonnull RemoveReason removeReason, @Nonnull Store<EntityStore> store)
        {
            if (holder.getComponent(CombatXpEligible.getComponentType()) == null) return;
            holder.removeComponent(CombatXpEligible.getComponentType());
        }
    }
}
