package me.antir.abilityframework.builtin.ability.data.summon;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3fc;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.DespawnComponent;
import com.hypixel.hytale.server.core.modules.time.TimeResource;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import com.hypixel.hytale.server.npc.role.Role;
import com.hypixel.hytale.server.spawning.ISpawnableWithModel;
import com.hypixel.hytale.server.spawning.SpawnTestResult;
import com.hypixel.hytale.server.spawning.SpawningContext;
import it.unimi.dsi.fastutil.Pair;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Summoned;
import me.antir.abilityframework.builtin.ability.components.markers.Summoner;
import org.joml.Vector3dc;

import javax.annotation.Nullable;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Spawns one owned NPC via {@link NPCPlugin#spawnEntity} and adds {@link Summoned} on the body, a
 * live entry in the owner's {@link TameRecord}, and the {@link Summoner} mark on the owner.
 *
 * <ul>
 * <li>The position is a request: {@link SpawningContext} finds a fit spot nearby or the spawn fails.
 *     Callers must treat null as an ordinary outcome.</li>
 * <li>{@code addComponent} may copy, so {@link Summoned} is fully built before it is added.</li>
 * <li>Needs a live Store: a command's execute, or inside {@code CommandBuffer.run}.</li>
 * </ul>
 */
public final class SummonSpawner
{
    private static final HytaleLogger LOG = HytaleLogger.forEnclosingClass();

    private SummonSpawner() {}

    public record Request(
        @Nullable Ref<EntityStore> owner,
        @Nullable UUID ownerUuid,
        String abilityId,
        String group,
        int casterLevel,
        long summonedAtTick,
        float leashRange,
        byte ownerLostPolicy,
        float ownerLostDelaySeconds,
        float lifetimeSeconds,
        boolean tamed,
        float captureThreshold,
        boolean tameOnDeath,
        boolean assist,
        boolean loseTameOnDeath,
        int upkeepStat,
        float upkeepPerSecond) {}

    /**
     * @return the spawned NPC, or null when the Role is not a spawnable model role or nowhere near
     *         {@code position} is fit to stand in.
     */
    @Nullable
    public static Ref<EntityStore> spawn(Store<EntityStore> store, Request request, int roleIndex,
                                         Vector3dc position, Rotation3fc rotation)
    {
        Builder<Role> roleBuilder = NPCPlugin.get().tryGetCachedValidRole(roleIndex);
        if (roleBuilder == null || !roleBuilder.isSpawnable() || !(roleBuilder instanceof ISpawnableWithModel spawnable))
        {
            LOG.at(Level.WARNING).log("SummonNpc: role index %d is not a spawnable model role", roleIndex);
            return null;
        }

        World world = store.getExternalData().getWorld();
        SpawningContext spawningContext = new SpawningContext();
        try
        {
            if (!spawningContext.setSpawnable(spawnable)) return null;
            if (!spawningContext.set(world, position.x(), position.y(), position.z())) return null;
            if (spawningContext.canSpawn() != SpawnTestResult.TEST_OK) return null;
            Model model = spawningContext.getModel();
            if (model == null) return null;

            Pair<Ref<EntityStore>, NPCComponent> result = NPCPlugin.get().spawnEntity(
                store, roleIndex, spawningContext.newPosition(), rotation, model,
                (npc, holder, s) ->
                {
                    Summoned tag = new Summoned();
                    tag.ownerUuid = request.ownerUuid();
                    tag.abilityId = request.abilityId();
                    tag.group = request.group();
                    tag.casterLevel = request.casterLevel();
                    tag.summonedAtTick = request.summonedAtTick();
                    tag.leashRange = request.leashRange();
                    tag.ownerLostPolicy = request.ownerLostPolicy();
                    tag.ownerLostDelaySeconds = Math.max(0.0f, request.ownerLostDelaySeconds());
                    tag.tamed = request.tamed();
                    tag.captureThreshold = request.captureThreshold();
                    tag.tameOnDeath = request.tameOnDeath();
                    tag.assist = request.assist();
                    tag.loseTameOnDeath = request.loseTameOnDeath();
                    tag.upkeepStat = request.upkeepStat();
                    tag.upkeepPerSecond = Math.max(0.0f, request.upkeepPerSecond());
                    holder.addComponent(Summoned.getComponentType(), tag);

                    if (request.lifetimeSeconds() > 0.0f)
                    {
                        TimeResource time = s.getResource(TimeResource.getResourceType());
                        holder.addComponent(DespawnComponent.getComponentType(),
                            DespawnComponent.despawnInSeconds(time, request.lifetimeSeconds()));
                    }
                },
                (npc, ref, s) ->
                {
                    Ref<EntityStore> owner = request.owner();
                    if (owner == null || !owner.isValid()) return;

                    // An untamed summon starts targeting its summoner.
                    if (!request.tamed()) SummonOrders.attack(s, ref, owner);

                    UUIDComponent uuid = s.getComponent(ref, UUIDComponent.getComponentType());
                    if (uuid == null) return;

                    // Recorded only once a body exists, so a failed spawn never leaves a phantom row
                    // for the cap to count. The mark gives damage-path systems an owner archetype.
                    SummonTames.ensureRow(s, owner, request.abilityId(), request.summonedAtTick())
                        .addLive(uuid.getUuid());
                    s.ensureAndGetComponent(owner, Summoner.getComponentType());
                });

            return result != null ? result.first() : null;
        }
        finally
        {
            spawningContext.releaseFull();
        }
    }
}
