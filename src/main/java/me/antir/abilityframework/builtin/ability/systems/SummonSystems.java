package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.builtin.npccombatactionevaluator.memory.TargetMemory;
import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.StoreSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.asset.type.attitude.Attitude;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.blackboard.Blackboard;
import com.hypixel.hytale.server.npc.blackboard.view.attitude.AttitudeView;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Summoned;
import me.antir.abilityframework.builtin.ability.components.markers.Summoner;
import me.antir.abilityframework.builtin.ability.data.summon.SummonOrders;
import me.antir.abilityframework.builtin.ability.data.summon.SummonTames;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.util.EntityStatsUtil;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.UUID;

/**
 * What being somebody's summon means to the world: whose side it is on, what it does when its owner
 * is fighting, and what becomes of it when its owner is gone.
 */
public final class SummonSystems
{
    private SummonSystems() {}

    /**
     * Answers "how does this NPC feel about that one" for owned summons, computed on demand as an
     * {@link AttitudeView} provider rather than stamped at spawn: engine attitude overrides expire, and
     * the Role default would then turn a tamed pet on its owner.
     *
     * <p>Mutates nothing and returns null where it has no opinion, so overrides, reputation and Role
     * defaults still apply around it (at {@link #PRIORITY}). Affects NPC targeting only, never what a
     * player may hit.
     */
    public static final class AttitudeLens extends StoreSystem<EntityStore>
    {
        /** Engine chain: override 0, reputation 100, Role map 200, default MAX. Lower runs first. */
        private static final int PRIORITY = 150;

        @Override
        public void onSystemAddedToStore(@Nonnull Store<EntityStore> store)
        {
            Blackboard blackboard = store.getResource(Blackboard.getResourceType());
            if (blackboard == null) return;

            AttitudeView view = blackboard.getView(AttitudeView.class, 0L);
            if (view == null) return;

            view.registerProvider(PRIORITY, AttitudeLens::resolve);
        }

        @Override
        public void onSystemRemovedFromStore(@Nonnull Store<EntityStore> store) {}

        /** {@code ref} forms the opinion of {@code target}; only owned summons have one here. */
        @Nullable
        private static Attitude resolve(@Nonnull Ref<EntityStore> ref, int selfRoleIndex,
                                        @Nonnull Ref<EntityStore> target, @Nonnull ComponentAccessor<EntityStore> access)
        {
            Summoned self = access.getComponent(ref, Summoned.getComponentType());
            if (self == null || self.ownerUuid == null) return null;

            boolean loyal = self.tamed;

            // Toward the owner: a tamed one is friendly, an untamed one fights until beaten.
            UUID targetUuid = uuidOf(access, target);
            if (targetUuid != null && self.isOwnedBy(targetUuid))
                return loyal ? Attitude.FRIENDLY : Attitude.HOSTILE;

            // Toward a sibling (same owner): same standing (both tamed, or both untamed) is friendly.
            // Mixed falls through on purpose, so DefendOwner can sic the pack on a wild one (Role
            // detection sensors only take Hostile and Neutral).
            Summoned other = access.getComponent(target, Summoned.getComponentType());
            if (other != null && self.ownerUuid.equals(other.ownerUuid))
                return loyal == other.tamed ? Attitude.FRIENDLY : null;

            // An order must also be an attitude: SummonOrders writes combat memory, but target
            // sensors filter by attitude first and a predator's default is Ignore, so orders against
            // NPCs would silently do nothing. Read off the combat memory, so the order is exactly as
            // live as that memory: closestHostile is the focus (never cleared on its own), and the
            // knownHostiles entry is the clock (decays about half a minute after losing sight).
            if (loyal)
            {
                TargetMemory memory = access.getComponent(ref, TargetMemory.getComponentType());
                if (memory != null)
                {
                    Ref<EntityStore> ordered = memory.getClosestHostile();
                    if (ordered != null && ordered.isValid() && ordered.getIndex() == target.getIndex()
                        && memory.getKnownHostiles().containsKey(target.getIndex()))
                        return Attitude.HOSTILE;
                }
            }
            return null;
        }
    }

    /**
     * Assist: a summon told to help joins its owner's fight from either side of the blow (the owner is
     * hit, or the owner hits). Bails immediately unless a party has summons out.
     */
    public static final class Assist extends DamageEventSystem
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled() || damage.getAmount() <= 0.0f) return;

            Ref<EntityStore> victim = chunk.getReferenceTo(entityIdx);
            Ref<EntityStore> attacker = DynamicMarkerSystems.attackerOf(damage);
            if (attacker == null || attacker.getIndex() == victim.getIndex()) return;

            sendAssisting(store, commandBuffer, victim, attacker);
            sendAssisting(store, commandBuffer, attacker, victim);
        }

        private static void sendAssisting(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                          Ref<EntityStore> owner, Ref<EntityStore> enemy)
        {
            // Per side: handle() runs for the victim, and either party may own a pack.
            if (!Summoner.isSummoner(store, owner)) return;

            // Never rally the pack against its own tamed member (friendly fire): the engine's predator
            // answers damage with a sixty-second hostile override at priority 0, outranking the lens, and
            // the brawl feeds itself. SummonTamingSystems.OwnerGuard cancels the damage; this is the
            // second line. An untamed one is fair game.
            Summoned enemyTag = enemy.isValid() ? commandBuffer.getComponent(enemy, Summoned.getComponentType()) : null;
            if (enemyTag != null && enemyTag.tamed && enemyTag.isOwnedBy(uuidOf(store, owner))) return;

            SummonTames.forEachLive(commandBuffer, owner, null, summon ->
            {
                // The enemy is one of the summons: never order it onto itself.
                if (summon.getIndex() == enemy.getIndex()) return;

                Summoned tag = commandBuffer.getComponent(summon, Summoned.getComponentType());
                if (tag == null || !tag.tamed || !tag.assist) return;
                SummonOrders.attack(commandBuffer, summon, enemy);
            });
        }
    }

    /**
     * Leashes a summon back when it strays and applies the owner-lost policy. Owner loss is asked on a
     * beat ("can I see my owner") rather than hooked, since logout, unload or death elsewhere raise no
     * event the summon can hear.
     */
    public static final class Tend extends EntityTickingSystem<EntityStore>
    {
        /** Every half second at 20 tps. */
        private static final int INTERVAL_TICKS = 10;

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(Summoned.getComponentType(), TransformComponent.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            long tick = store.getExternalData().getWorld().getTick();

            // Staggered by entity index.
            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);
            if ((tick + self.getIndex()) % INTERVAL_TICKS != 0) return;

            Summoned tag = chunk.getComponent(entityIdx, Summoned.getComponentType());
            if (tag == null) return;

            Ref<EntityStore> owner = tag.owner(store);
            if (owner == null)
            {
                ownerLost(store, commandBuffer, self, tag, tick);
                return;
            }
            tag.ownerLostAtTick = 0L;

            // The Summoner mark is session-local; restore it for an owner who logged back in. Through
            // PendingAttach so many summons of one owner place one mark.
            PendingAttach.attach(commandBuffer, owner, Summoner.getComponentType(), Summoner::new, tick);

            if (tag.leashRange <= 0.0f) return;

            TransformComponent mine = chunk.getComponent(entityIdx, TransformComponent.getComponentType());
            TransformComponent theirs = store.getComponent(owner, TransformComponent.getComponentType());
            if (mine == null || theirs == null) return;

            Vector3d here = mine.getPosition();
            Vector3d there = theirs.getPosition();
            if (here.distanceSquared(there) <= tag.leashRange * tag.leashRange) return;

            // Teleported, not pathed: a summon past its leash is usually stuck where the brain cannot path.
            mine.setPosition(there);
        }

        private static void ownerLost(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                      Ref<EntityStore> self, Summoned tag, long tick)
        {
            switch (tag.ownerLostPolicy)
            {
                case Summoned.ON_OWNER_LOST_CONTINUE:
                    return;

                case Summoned.ON_OWNER_LOST_RELEASE:
                    // Dropping the tag makes it an ordinary wild animal again (Role defaults apply).
                    commandBuffer.tryRemoveComponent(self, Summoned.getComponentType());
                    return;

                default:
                    if (tag.ownerLostDelaySeconds > 0.0f)
                    {
                        if (tag.ownerLostAtTick == 0L)
                        {
                            tag.ownerLostAtTick = tick;
                            return;
                        }
                        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
                        if (tick - tag.ownerLostAtTick < Math.round(tag.ownerLostDelaySeconds * tps)) return;
                    }
                    commandBuffer.tryRemoveEntity(self, RemoveReason.REMOVE);
            }
        }
    }

    /**
     * A per-second drain on the owner for keeping each summon out, charged every tick per body (so the
     * pool, not a headcount, decides how many stand). Running dry removes it with {@code REMOVE}, the
     * same ending as {@code Recall}, so death watchers do not fire; {@code SummonTamingSystems.Sweep}
     * still clears the ledger. Every body of a dry owner goes on the same tick.
     */
    public static final class Upkeep extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(Summoned.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Summoned tag = chunk.getComponent(entityIdx, Summoned.getComponentType());
            if (tag == null || tag.upkeepPerSecond <= 0.0f || tag.upkeepStat < 0) return;

            Ref<EntityStore> owner = tag.owner(store);
            // Nobody to charge: Tend applies the owner-lost policy (which may be Release).
            if (owner == null) return;

            // deltaTime, so a long tick bills for exactly how long it stood.
            float owed = tag.upkeepPerSecond * deltaTime;
            if (owed <= 0.0f) return;

            EntityStatMap stats = store.getComponent(owner, EntityStatMap.getComponentType());
            EntityStatValue value = stats != null ? EntityStatsUtil.getStat(stats, tag.upkeepStat) : null;
            if (value != null && value.get() >= owed)
            {
                stats.subtractStatValue(tag.upkeepStat, owed);
                return;
            }

            // Cannot pay: removed, not left standing on credit.
            commandBuffer.tryRemoveEntity(chunk.getReferenceTo(entityIdx), RemoveReason.REMOVE);
        }
    }

    /** The entity's UUID, or null; also asked by {@code SummonTamingSystems}. */
    @Nullable
    static UUID uuidOf(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        UUIDComponent uuid = access.getComponent(ref, UUIDComponent.getComponentType());
        return uuid != null ? uuid.getUuid() : null;
    }
}
