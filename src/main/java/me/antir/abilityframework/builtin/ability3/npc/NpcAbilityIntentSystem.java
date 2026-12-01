package me.antir.abilityframework.builtin.ability3.npc;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastRequestEvent;
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import org.joml.Vector3d;

import javax.annotation.Nonnull;

/**
 * Drains {@link NpcAbilityIntent}: applies pending grants, accumulates charge sessions,
 * and fires the resulting cast through the SAME request funnel players use
 * ({@code Origin.AI}, deferred on the command buffer) — busy/cost/cooldown all apply and
 * a rejected request simply fizzles. Archetype-scoped; NPCs without the mailbox cost
 * nothing, and an idle mailbox is a couple of branch checks.
 */
public final class NpcAbilityIntentSystem extends EntityTickingSystem<EntityStore>
{
    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(NpcAbilityIntent.getComponentType());
    }

    @Override
    public void tick(float dt, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        NpcAbilityIntent intent = archetypeChunk.getComponent(entityIdx, NpcAbilityIntent.getComponentType());
        if (intent == null) return;

        Ref<EntityStore> self = archetypeChunk.getReferenceTo(entityIdx);
        if (intent.grantAbilities != null)
        {
            // Role-granted casters need a seeded attribute map or every AttributeCalculator
            // reads 0 (zero-damage casts). Ensure it exists (deferred add — grants stay
            // queued until it lands), then replay defaults + derived outputs once.
            EntityAttributeMap attributes = store.getComponent(self, EntityAttributeMap.getComponentType());
            if (attributes == null)
            {
                // PendingComponents, not the engine's ensure: a role granting a kit AND a deck runs
                // this system and NpcCombatDeckSystem on the same tick, and that system waits on the
                // very same map. The engine's ensure reads only the committed store, so both would
                // queue an add and the second flush would throw. Dedup only holds if every writer
                // shares the registry, so both sides go through it.
                PendingComponents.ensure(store, commandBuffer, self, EntityAttributeMap.getComponentType());
            }
            else
            {
                attributes.update();
                AttributeService.reseedOutputs(self, store);
                // Authored kit: bypass the unlock gate. Those gates are player progression
                // (technique levels, prerequisite abilities, attribute thresholds) an NPC has no
                // way to satisfy, so without this a role-granted capstone enters the book LOCKED
                // and every cast of it silently fails the castable check for the NPC's whole life.
                for (int i = 0; i < intent.grantAbilities.length; i++)
                    AbilityApi.learn(commandBuffer, self, intent.grantAbilities[i], intent.grantLevels[i], true);
                intent.grantAbilities = null;
                intent.grantLevels = null;
            }
        }

        // The stuck-evaluator watchdog. A Self-target combat action is left CURRENT on purpose
        // while its charge winds up, and the engine will never time that out for us, so AAF
        // counts the deadline down here. Two ways out, cheapest first: the session behind it
        // was cancelled or stolen (that action is dead NOW, no reason to sit through the rest
        // of the lease), or it quietly went missing and the deadline expires.
        if (intent.caeOrphaned)
        {
            intent.caeOrphaned = false;
            intent.caeDeadlineSeconds = 0.0f;
            NpcAbilities.breakStalledSelfAction(commandBuffer, self);
        }
        else if (intent.caeDeadlineSeconds > 0.0f && (intent.caeDeadlineSeconds -= dt) <= 0.0f)
        {
            intent.caeDeadlineSeconds = 0.0f;
            NpcAbilities.breakStalledSelfAction(commandBuffer, self);
        }

        // Track the target for the whole session, not just the firing tick — a 2s domain
        // windup (or any charge) would otherwise drift off-target with the body motion and
        // fire wherever the NPC happened to wander-face.
        if (intent.isActive()) aimAt(store, self, intent.targetRef);

        switch (intent.mode)
        {
            case NpcAbilityIntent.MODE_INSTANT:
                fire(store, commandBuffer, self, intent, 0.0f);
                break;
            case NpcAbilityIntent.MODE_TIMED:
                intent.heldSeconds += dt;
                if (intent.releaseRequested || intent.heldSeconds >= intent.fireAtSeconds)
                    fire(store, commandBuffer, self, intent, intent.heldSeconds);
                break;
            case NpcAbilityIntent.MODE_HOLD:
                intent.heldSeconds += dt;
                if (intent.releaseRequested || (intent.maxSeconds > 0.0f && intent.heldSeconds >= intent.maxSeconds))
                    fire(store, commandBuffer, self, intent, intent.heldSeconds);
                break;
            default:
                break;
        }
    }

    private static void fire(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                             Ref<EntityStore> self, NpcAbilityIntent intent, float chargeSeconds)
    {
        aimAt(store, self, intent.targetRef);
        if (intent.fromCae)
        {
            // The good ending: the charge fired, so the action it was holding is finished
            // properly. Disarm the watchdog by hand — clear() below would otherwise read the
            // still-set fromCae as an interruption and orphan an action that just completed.
            NpcAbilities.completeCaePending(commandBuffer, self);
            intent.fromCae = false;
            intent.caeDeadlineSeconds = 0.0f;
        }
        if (!intent.slotName.isEmpty())
            pressSlot(store, commandBuffer, self, intent, chargeSeconds);
        else if (intent.moveName.isEmpty())
            AbilityApi.requestCast(commandBuffer, self, intent.abilityId,
                AbilityCastRequestEvent.Origin.AI, chargeSeconds, intent.forced);
        else
            AbilityApi.requestCast(commandBuffer, self, intent.abilityId, intent.moveName,
                AbilityCastRequestEvent.Origin.AI, chargeSeconds);
        intent.clear();
    }

    /**
     * The PRESS path: resolve what the named slot casts right now and dispatch that — the
     * same two steps {@code CastMoveInteraction} runs for a player press, so slot overrides
     * (SetMoveSlot), variant bits and unlock state all decide the move identically. This is
     * what lets an NPC own a toggle: press Use and the domain opens, press Use again and the
     * override installed by Summon has already pointed the slot at Unsummon, so it collapses.
     *
     * <p>Nothing resolving on the slot is a legitimate outcome (every candidate move is
     * variant- or unlock-gated right now), not an error — the press is simply dropped, the
     * same as a player pressing a dead slot.
     */
    private static void pressSlot(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                  Ref<EntityStore> self, NpcAbilityIntent intent, float chargeSeconds)
    {
        AbilityProgram program = AbilityDefinitions.programFor(store, self, intent.abilityId);
        if (program == null) return;
        int slot = AbilityBooks.slotOf(store, self, intent.abilityId);
        if (slot < 0) return;
        int ordinal = SlotRegistry.id(intent.slotName);
        int move = AbilityActivator.resolveMoveAtOrdinal(store, commandBuffer, self, program, slot, ordinal);
        if (move < 0) return;
        AbilityActivator.castMove(store, commandBuffer, self, intent.abilityId, move, intent.targetRef,
            ordinal, chargeSeconds);
    }

    /**
     * Snaps the caster's body yaw and head look onto the target just before the cast
     * fires — AI casts bypass the engine's pending-attack aim machinery, and every
     * look-anchored payload (card sweeps, rays, volleys) fires along the head direction.
     */
    private static void aimAt(Store<EntityStore> store, Ref<EntityStore> self, Ref<EntityStore> target)
    {
        if (target == null || !target.isValid()) return;
        TransformComponent selfTransform = store.getComponent(self, TransformComponent.getComponentType());
        TransformComponent targetTransform = store.getComponent(target, TransformComponent.getComponentType());
        if (selfTransform == null || targetTransform == null) return;

        Vector3d dir = new Vector3d(targetTransform.getPosition()).sub(selfTransform.getPosition());
        double horiz = dir.x * dir.x + dir.z * dir.z;
        if (horiz < 1.0e-8) return;

        float yaw = (float) Math.atan2(-dir.x, -dir.z);
        double len = Math.sqrt(horiz + dir.y * dir.y);
        // Engine convention (Vector3dUtil.setYawPitch): direction.y = +sin(pitch) — pitch is
        // POSITIVE looking UP. The old negated form mirrored the aim vertically, so an NPC
        // whose target stood below eye level snapped its casts into the sky.
        float pitch = (float) Math.asin(dir.y / len);

        selfTransform.getRotation().setYaw(yaw);
        HeadRotation head = store.getComponent(self, HeadRotation.getComponentType());
        if (head != null)
        {
            Rotation3f rotation = head.getRotation();
            rotation.setYaw(yaw);
            rotation.setPitch(pitch);
        }
    }
}
