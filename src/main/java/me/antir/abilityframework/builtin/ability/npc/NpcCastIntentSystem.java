package me.antir.abilityframework.builtin.ability.npc;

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
import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.ability.api.events.CastRequest;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.actions.state.SetState;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutBar;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import org.joml.Vector3d;

import javax.annotation.Nonnull;

/**
 * Drains {@link NpcCastIntent}: applies pending grants and equips, makes the press, holds the input
 * down, and lets go when told. The hold is refreshed every tick because {@code AbilityCast.heldTick}
 * must keep moving or the runner reads the input as released; a lost mailbox therefore cannot strand a
 * charge.
 */
public final class NpcCastIntentSystem extends EntityTickingSystem<EntityStore>
{
    /** Grant source for role-authored grants, independent of any other claim. */
    private static final String GRANT_SOURCE = "npc";

    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(NpcCastIntent.getComponentType());
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        NpcCastIntent intent = chunk.getComponent(entityIdx, NpcCastIntent.getComponentType());
        if (intent == null) return;

        Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);
        long tick = store.getExternalData().getWorld().getTick();
        int tps = store.getExternalData().getWorld().getTps();

        // Grants first and may stall the whole mailbox a tick: a press before the learn resolves to nothing.
        if (intent.grants != null && !applyGrants(store, commandBuffer, self, intent, tick)) return;
        // After the grants: an unlock writes on the library row, which needs the ability learned.
        if (intent.unlockMoves != null) applyUnlockMoves(commandBuffer, self, intent);
        if (intent.grantMods != null) applyGrantMods(commandBuffer, self, intent, tick, tps);
        if (intent.equips != null) applyEquips(commandBuffer, self, intent, tick);

        watchdog(commandBuffer, self, intent, deltaTime);

        // Before the session, so a switch and a cast on the same tick cast in the new stance.
        if (!intent.armState.isEmpty())
        {
            SetState.arm(commandBuffer, self, intent.armAbility, intent.armState, tick, tps);
            intent.armAbility = "";
            intent.armState = "";
        }

        if (intent.interruptRequested)
        {
            intent.interruptRequested = false;
            String filter = intent.interruptAbility;
            boolean a7 = NpcAbility7.owns(filter);
            // An empty filter means whatever is running, in either generation.
            if ((a7 || filter.isEmpty()) && NpcAbility7.running())
                NpcAbility7.interrupt(store, commandBuffer, self, filter.isEmpty() ? null : filter);
            if (!a7 && matchesRunning(commandBuffer, self, filter))
                AbilitySystems.interrupt(commandBuffer, self, intent.interruptForce);
            intent.interruptAbility = "";
            intent.interruptForce = false;
        }

        if (intent.abandonedA7Lane != NpcAbility7.NO_LANE)
        {
            // Fired rather than cancelled: the charge was paid for, as gen-4's lapsed hold fired too.
            if (NpcAbility7.holding(commandBuffer, self, intent.abandonedA7Lane, intent.abandonedA7CastId))
                NpcAbility7.release(store, commandBuffer, self, intent.abandonedA7Lane);
            intent.abandonedA7Lane = NpcAbility7.NO_LANE;
        }

        if (!intent.isActive()) return;

        // Every tick of the session, so a long wind-up does not drift off target.
        aimAt(store, self, intent.targetRef);

        if (!intent.pressed)
        {
            if (NpcAbility7.owns(intent.abilityId)) pressA7(store, commandBuffer, self, intent);
            else press(store, commandBuffer, self, intent, tick, tps);
            return;
        }
        if (intent.a7Lane != NpcAbility7.NO_LANE) holdA7(store, commandBuffer, self, intent, deltaTime);
        else hold(store, commandBuffer, self, intent, deltaTime, tick);
    }

    // ======================== ABILITY7 ========================
    /**
     * The Ability7 press. A charge parks in its Charge phase on its own, so a tap of a charged move is a
     * press and an immediate release; an instant or toggled move has already started by the time this returns.
     */
    private static void pressA7(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> self, NpcCastIntent intent)
    {
        int lane = NpcAbility7.press(store, commandBuffer, self, intent.abilityId, intent.move.isEmpty() ? null : intent.move);
        intent.pressed = true;
        intent.heldSeconds = 0.0f;
        if (lane == NpcAbility7.NO_LANE)
        {
            finish(commandBuffer, self, intent);
            return;
        }

        if (intent.mode == NpcCastIntent.MODE_TAP)
        {
            if (NpcAbility7.charging(commandBuffer, self, lane)) NpcAbility7.release(store, commandBuffer, self, lane);
            finish(commandBuffer, self, intent);
            return;
        }
        intent.a7Lane = lane;
        intent.a7CastId = NpcAbility7.castIdOn(commandBuffer, self, lane);
    }

    /** {@link #hold} for an Ability7 session: nothing to refresh, only the let-go to decide. */
    private static void holdA7(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                               Ref<EntityStore> self, NpcCastIntent intent, float deltaTime)
    {
        if (!NpcAbility7.holding(commandBuffer, self, intent.a7Lane, intent.a7CastId))
        {
            finish(commandBuffer, self, intent);
            return;
        }

        intent.heldSeconds += deltaTime;

        if (intent.cancelRequested)
        {
            NpcAbility7.cancel(store, commandBuffer, self, intent.a7Lane);
            finish(commandBuffer, self, intent);
            return;
        }

        boolean timedOut = intent.mode == NpcCastIntent.MODE_TIMED && intent.heldSeconds >= intent.fireAtSeconds;
        boolean capped = intent.maxSeconds > 0.0f && intent.heldSeconds >= intent.maxSeconds;
        if (intent.releaseRequested || timedOut || capped)
        {
            NpcAbility7.release(store, commandBuffer, self, intent.a7Lane);
            finish(commandBuffer, self, intent);
        }
    }

    // ======================== THE PRESS ========================
    /** A tap presses with the input already up; other modes press it down and {@link #hold} keeps it there. */
    private static void press(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                              Ref<EntityStore> self, NpcCastIntent intent, long tick, int tps)
    {
        // Before the request, so the cast uses the stance just chosen.
        if (!intent.state.isEmpty())
            SetState.arm(commandBuffer, self, intent.abilityId, intent.state, tick, tps);

        boolean held = intent.mode != NpcCastIntent.MODE_TAP;
        String abilityId = intent.abilityId.isEmpty() ? null : intent.abilityId;

        CastRequest request = NpcAbilities.request(store, commandBuffer, self, CastRequest.Purpose.ACTIVATE,
            abilityId, intent.bar.isEmpty() ? null : intent.bar, intent.slot, intent.input,
            intent.move.isEmpty() ? null : intent.move, held, intent.forced);
        if (intent.targetRef != null && intent.targetRef.isValid()) request.setSeededTarget(intent.targetRef);

        AbilitySystems.activate(request);

        intent.pressed = true;
        intent.heldSeconds = 0.0f;

        // A tap or a refused press has nothing to hold; keeping the session would pin the evaluator.
        if (!held || !request.castable()) finish(commandBuffer, self, intent);
    }

    // ======================== THE HOLD ========================
    /**
     * Keeps the input down and lets go when told. Release ("fire with what I built") and cancel are
     * distinct and the phase decides what each means, so {@code StopAbility} routes here.
     */
    private static void hold(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                             Ref<EntityStore> self, NpcCastIntent intent, float deltaTime, long tick)
    {
        // Resolved inline or already ended: nothing left to hold.
        if (NpcAbilities.heldCast(commandBuffer, self, intent.slot) == null)
        {
            finish(commandBuffer, self, intent);
            return;
        }

        intent.heldSeconds += deltaTime;

        if (intent.cancelRequested)
        {
            AbilitySystems.release(commandBuffer, self, intent.slot, true);
            finish(commandBuffer, self, intent);
            return;
        }

        boolean timedOut = intent.mode == NpcCastIntent.MODE_TIMED && intent.heldSeconds >= intent.fireAtSeconds;
        boolean capped = intent.maxSeconds > 0.0f && intent.heldSeconds >= intent.maxSeconds;
        if (intent.releaseRequested || timedOut || capped)
        {
            AbilitySystems.release(commandBuffer, self, intent.slot, false);
            finish(commandBuffer, self, intent);
            return;
        }

        AbilitySystems.hold(commandBuffer, self, intent.slot, tick);
    }

    /**
     * The one session exit, so the evaluator is always told. Clears {@code fromCae} before
     * {@code clear()}, which would otherwise treat it as an orphan.
     */
    private static void finish(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self, NpcCastIntent intent)
    {
        if (intent.fromCae)
        {
            NpcAbilities.completeCaePending(commandBuffer, self);
            intent.fromCae = false;
            intent.caeDeadlineSeconds = 0.0f;
        }
        intent.clear();
    }

    /** An empty filter matches anything. */
    private static boolean matchesRunning(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self, String filter)
    {
        if (filter == null || filter.isEmpty()) return true;

        AbilityCast cast = commandBuffer.getComponent(self, AbilityCast.getComponentType());
        Program program = cast != null ? cast.program : null;
        return program != null && program.id().equalsIgnoreCase(filter);
    }

    // ======================== THE WATCHDOG ========================
    /** Counts down, or short-circuits, the lease on a stalled Self action ({@link NpcAbilities#breakStalledSelfAction}). */
    private static void watchdog(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                 NpcCastIntent intent, float deltaTime)
    {
        if (intent.caeOrphaned)
        {
            intent.caeOrphaned = false;
            intent.caeDeadlineSeconds = 0.0f;
            NpcAbilities.breakStalledSelfAction(commandBuffer, self);
        }
        else if (intent.caeDeadlineSeconds > 0.0f && (intent.caeDeadlineSeconds -= deltaTime) <= 0.0f)
        {
            intent.caeDeadlineSeconds = 0.0f;
            NpcAbilities.breakStalledSelfAction(commandBuffer, self);
        }
    }

    // ======================== GRANTS AND EQUIPS ========================
    /**
     * Learns everything queued, once the NPC has an attribute map.
     *
     * <ul>
     * <li>Waits for the map: learning before it is seeded computes attribute-scaled formulas from zero
     *     for the entity's whole life.</li>
     * <li>{@link PendingAttach}, not ensure: two writers on one tick (kit and deck) would both queue an
     *     add, since a command buffer cannot see its own pending adds, and the second flush throws.</li>
     * <li>{@link AbilityApi#grant}, not learn: NPCs cannot satisfy player unlock gates, so a gated ability
     *     would stay locked forever.</li>
     * </ul>
     *
     * @return false to retry next tick
     */
    private static boolean applyGrants(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                       Ref<EntityStore> self, NpcCastIntent intent, long tick)
    {
        EntityAttributeMap attributes = store.getComponent(self, EntityAttributeMap.getComponentType());
        if (attributes == null)
        {
            PendingAttach.attach(commandBuffer, self, EntityAttributeMap.getComponentType(),
                EntityAttributeMap::new, tick);
            return false;
        }

        attributes.update();
        AttributeService.reseedOutputs(self, commandBuffer);

        for (NpcCastIntent.Grant grant : intent.grants)
        {
            if (NpcAbility7.owns(grant.abilityId())) NpcAbility7.learn(store, commandBuffer, self, grant.abilityId(), grant.level());
            else AbilityApi.grant(commandBuffer, self, tick, grant.abilityId(), grant.level(), GRANT_SOURCE);
        }

        intent.grants = null;
        return true;
    }

    /** Opens single gated moves, spelled {@code "AbilityId/MoveName"}. */
    private static void applyUnlockMoves(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                         NpcCastIntent intent)
    {
        for (String entry : intent.unlockMoves)
        {
            int split = entry.indexOf('/');
            if (split <= 0 || split >= entry.length() - 1) continue;
            AbilityApi.unlockMove(commandBuffer, self, entry.substring(0, split), entry.substring(split + 1));
        }
        intent.unlockMoves = null;
    }

    /**
     * Holds mods spelled {@code "ModId:stacks"}, indefinitely (unsaved; the role re-applies on spawn).
     * One source per mod id, because {@code grantMod} replaces what a source holds.
     */
    private static void applyGrantMods(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                       NpcCastIntent intent, long tick, int tps)
    {
        for (String entry : intent.grantMods)
        {
            int split = entry.lastIndexOf(':');
            if (split <= 0 || split >= entry.length() - 1) continue;

            String modId = entry.substring(0, split);
            int stacks;
            try
            {
                stacks = Integer.parseInt(entry.substring(split + 1));
            }
            catch (NumberFormatException ignored)
            {
                continue;
            }
            // An Ability7 modifier of that id is set on the NPC's ability set instead (it persists with the set; the
            // role re-applies the same stacks on spawn, so the two never disagree).
            if (me.antir.abilityframework.builtin.ability7.api.Ability7Api.hasModifier(modId))
            {
                me.antir.abilityframework.builtin.ability7.api.Ability7Api.setModifier(commandBuffer.getStore(), commandBuffer, self, modId, stacks);
                continue;
            }
            AbilityApi.grantMod(commandBuffer, self, tick, tps, GRANT_SOURCE + ':' + modId, modId, stacks, 0f);
        }
        intent.grantMods = null;
    }

    /**
     * Slots everything queued, creating missing bars. Uses {@code bar.setSlot} rather than
     * {@link AbilityApi#equip} to skip the player-facing tag filter and duplicate rule.
     */
    private static void applyEquips(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                    NpcCastIntent intent, long tick)
    {
        AbilityLoadoutComponent loadout = commandBuffer.getComponent(self, AbilityLoadoutComponent.getComponentType());
        if (loadout == null)
        {
            // Cannot hold abilities: drop the queue rather than retrying it every tick.
            intent.equips = null;
            intent.equipActiveBar = "";
            return;
        }

        for (NpcCastIntent.Equip equip : intent.equips)
        {
            String barName = equip.bar();
            LoadoutBar bar = barName.isEmpty() ? loadout.activeBar() : loadout.bar(barName);
            if (bar == null)
            {
                if (barName.isEmpty()) continue;
                bar = new LoadoutBar(barName, Math.max(1, equip.capacity()));
                loadout.pushBar(bar);
            }
            bar.setSlot(equip.slot(), equip.abilityId());
        }

        // NPCs have no item or menu to focus a bar, so focus it outright.
        if (!intent.equipActiveBar.isEmpty()) loadout.setActiveBar(intent.equipActiveBar);

        loadout.markEquippedStale();
        intent.equips = null;
        intent.equipActiveBar = "";
    }

    // ======================== AIM ========================
    /**
     * Snaps body yaw and head look onto the target. AI casts bypass the engine's pending-attack aim,
     * and look-anchored payloads fire along the head direction.
     */
    private static void aimAt(Store<EntityStore> store, Ref<EntityStore> self, Ref<EntityStore> target)
    {
        if (target == null || !target.isValid()) return;

        TransformComponent selfTransform = store.getComponent(self, TransformComponent.getComponentType());
        TransformComponent targetTransform = store.getComponent(target, TransformComponent.getComponentType());
        if (selfTransform == null || targetTransform == null) return;

        Vector3d direction = new Vector3d(targetTransform.getPosition()).sub(selfTransform.getPosition());
        double horizontal = direction.x * direction.x + direction.z * direction.z;
        if (horizontal < 1.0e-8) return;

        float yaw = (float) Math.atan2(-direction.x, -direction.z);
        double length = Math.sqrt(horizontal + direction.y * direction.y);
        // Engine convention (Vector3dUtil.setYawPitch): pitch is positive looking up. Do not negate.
        float pitch = (float) Math.asin(direction.y / length);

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
