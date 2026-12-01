package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3fc;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.modules.entity.DespawnComponent;
import com.hypixel.hytale.server.core.modules.time.TimeResource;
import com.hypixel.hytale.server.core.universe.PlayerRef;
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
import me.antir.abilityframework.builtin.ability3.core.spawn.OwnerLostPolicies;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTaming;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.TamedSummonBehavior;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.UUID;
import java.util.logging.Level;

/**
 * Spawns one owned engine NPC and wires it into the summon model. Rides the engine's own
 * {@link NPCPlugin#spawnEntity} (so the Role/brain/pathing boot as for any NPC) and grafts on
 * our pieces: {@link Construct} provenance (owner/group/leash/desummon, reused so the
 * existing SummonPolicySystems handle owner-loss + leashing), a baseline {@link SummonTaming},
 * any authored {@link SummonInit}s (taming mode, future per-summon setup), an optional
 * auto-despawn, and an entry in the owner's {@link SummonTracker}.
 *
 * <p>The model is resolved from the role via a {@link SpawningContext} (the engine's
 * {@code spawnNPCWithColumnProbe} path) — a null model spawns an INVISIBLE NPC. Custom setup
 * runs on the holder in {@code preAddToWorld}; the owner attitude is computed per-query by
 * {@link me.antir.abilityframework.systems.construct.SummonAttitudeSystem} from the summon's
 * {@link Construct} owner + {@link SummonTaming#tamed} flag (never stored, so it can't expire
 * and revert a loyal pet). Must be called with a live Store: a command's execute, or inside
 * {@code CommandBuffer.run} from an ability action.
 */
public final class SummonSpawner
{
    private static final HytaleLogger LOG = HytaleLogger.forEnclosingClass();

    private SummonSpawner() {}

    /**
     * @return the spawned NPC ref, or null if the role isn't a spawnable model role or no valid
     *         spot was found near {@code position}.
     */
    public static Ref<EntityStore> spawn(
        Store<EntityStore> store,
        Ref<EntityStore> owner,
        UUID ownerUuid,
        int roleIndex,
        Vector3dc position,
        Rotation3fc rotation,
        String abilityId,
        String group,
        int casterLevel,
        long castId,
        float leashRange,
        String ownerLostPolicy,
        float ownerLostDelaySeconds,
        SummonInit[] inits,
        float lifetimeSeconds)
    {
        Builder<Role> roleBuilder = NPCPlugin.get().tryGetCachedValidRole(roleIndex);
        if (roleBuilder == null || !roleBuilder.isSpawnable() || !(roleBuilder instanceof ISpawnableWithModel spawnable))
        {
            LOG.at(Level.WARNING).log("summon: role index %d is not a spawnable model role", roleIndex);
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

            Vector3d spawnPosition = spawningContext.newPosition();
            String safeGroup = group != null ? group : "";

            Pair<Ref<EntityStore>, NPCComponent> result = NPCPlugin.get().spawnEntity(
                store, roleIndex, spawnPosition, rotation, model,
                // preAddToWorld: graft provenance + a baseline taming, then run authored inits.
                (npc, holder, s) ->
                {
                    Construct tag = new Construct();
                    tag.ownerUuid = ownerUuid;
                    tag.abilityId = abilityId != null ? abilityId : "";
                    tag.group = safeGroup;
                    tag.casterLevelAtSpawn = casterLevel;
                    tag.castId = castId;
                    tag.leashRange = leashRange;
                    tag.ownerLostPolicy = ownerLostPolicy != null ? ownerLostPolicy : OwnerLostPolicies.CONTINUE.policyName();
                    tag.ownerLostDelaySeconds = Math.max(0.0f, ownerLostDelaySeconds);
                    holder.addComponent(Construct.getComponentType(), tag);

                    if (lifetimeSeconds > 0.0f)
                    {
                        TimeResource time = s.getResource(TimeResource.getResourceType());
                        holder.addComponent(DespawnComponent.getComponentType(), DespawnComponent.despawnInSeconds(time, lifetimeSeconds));
                    }

                    // Baseline taming (allied by default); inits author the mode, THEN it's added
                    // once fully configured — addComponent may copy the component, so never mutate
                    // after adding (the rest of the spawn builds each component before addComponent).
                    SummonTaming taming = new SummonTaming();
                    taming.tamed = true;
                    if (inits != null)
                    {
                        SummonContext context = new SummonContext(holder, s, owner, ownerUuid,
                            abilityId != null ? abilityId : "", casterLevel, taming);
                        for (SummonInit init : inits)
                            if (init != null) init.initHolder(context);
                    }
                    holder.addComponent(SummonTaming.getComponentType(), taming);

                    // The summon's handle to its owner-side TameData entry. NPC spawns bypass
                    // BuilderSystem's behavior attach fan-out, so it's grafted directly like the
                    // rest of the summon components.
                    if (abilityId != null && !abilityId.isEmpty())
                    {
                        TamedSummonBehavior link = new TamedSummonBehavior();
                        link.init(abilityId);
                        holder.addComponent(TamedSummonBehavior.componentType(), link);
                    }
                },
                // postSpawn: derive attitude from the resulting taming, then track it.
                (npc, ref, s) ->
                {
                    if (owner != null)
                    {
                        SummonTaming taming = s.getComponent(ref, SummonTaming.getComponentType());
                        boolean tamed = taming == null || taming.tamed;
                        // Attitude toward the owner is no longer stamped here: SummonAttitudeSystem
                        // computes it per-query from Construct + SummonTaming.tamed, so it can't
                        // expire and flip a loyal pet hostile (the old overrideAttitude bug).

                        // Untamed Conquer/Subdue summons make the caster their FIRST target (a normal
                        // hostile that happens to start on you) instead of waiting to detect them; they
                        // can still re-target other things afterward.
                        if (!tamed) SummonCommands.directAttack(s, ref, owner);

                        SummonTracker tracker = s.ensureAndGetComponent(owner, SummonTracker.getComponentType());
                        UUIDComponent uuid = s.getComponent(ref, UUIDComponent.getComponentType());
                        if (uuid != null) tracker.add(uuid.getUuid(), safeGroup);

                        // Feedback (also confirms taming decoded: "hostile" means a Conquer/Subdue
                        // Init was applied; "at your side" means allied/tamed or no taming Init).
                        PlayerRef player = s.getComponent(owner, PlayerRef.getComponentType());
                        if (player != null)
                            player.sendMessage(Message.raw(tamed
                                ? "Summoned — at your side."
                                : "Summoned — hostile; defeat it to tame."));
                    }
                });

            return result != null ? result.first() : null;
        }
        finally
        {
            spawningContext.releaseFull();
        }
    }
}
