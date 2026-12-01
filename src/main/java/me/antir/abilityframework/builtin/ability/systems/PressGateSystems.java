package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.dependency.SystemGroupDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.api.events.CastRequest;
import me.antir.abilityframework.builtin.ability.components.runtime.input.MovementArbiter;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.cast.InputPolicy;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.data.registry.InputPolicyRegistry;
import me.antir.abilityframework.components.PendingAttach;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.Set;

/**
 * The stage between a press and its cast, where a button the game also uses for something else (the
 * dodge key doubling as sprint) finds out which the player meant.
 *
 * <ul>
 * <li>{@link PressGate} runs last among the gates, so a parked press has already resolved and passed
 *     every gate, and its {@code Failed} fallback was decided while the interaction chain was still
 *     live. A refused press (dry pool) is refused on the press tick, and only a press that would cast
 *     pays the settle.</li>
 * <li>{@link Settle} reaches the verdict as a sweep: once the interaction is over the only thing left
 *     is the press parked on the entity's {@link MovementArbiter}.</li>
 * </ul>
 *
 * @see InputPolicy for the authored shape and what each window is waiting for
 */
public final class PressGateSystems
{
    private PressGateSystems() {}

    /**
     * Parks a press whose button is still in dispute. Match-all, gated on
     * {@link InputPolicyRegistry#any()} first.
     */
    public static final class PressGate extends CastGateSystems.GateSystem
    {
        @Override
        public Set<Dependency<EntityStore>> getDependencies()
        {
            // Dead last: every cheaper refusal answers now rather than a settle later.
            return Set.of(new SystemGroupDependency<>(Order.AFTER, AbilityModule.get().getResolveCastGroup()),
                new SystemDependency<EntityStore, CastGateSystems.CostGate>(Order.AFTER, CastGateSystems.CostGate.class));
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CastRequest event)
        {
            if (!InputPolicyRegistry.any()) return;

            // A probe commits nothing, and parking is a commitment.
            if (event.isProbe() || event.isCancelled()) return;

            // The release of a press this gate already held.
            if (event.isSettled()) return;

            // Keyed on the physical button, not the meaning: a double tap ("Dodge#2") or chord
            // ("Dodge^Alt") is still that key and must be arbitrated. input() for requests with no
            // button (NPC, menu, script).
            int button = event.button() != Inputs.NONE ? event.button() : event.input();
            InputPolicy policy = InputPolicyRegistry.of(button);
            if (policy == null || !policy.waits()) return;

            Ref<EntityStore> caster = chunk.getReferenceTo(index);
            long tick = store.getExternalData().getWorld().getTick();
            int tps = store.getExternalData().getWorld().getTps();

            // A detached context: event.context() would build a whole cast for one comparison.
            AbilityContext ctx = AbilitySystems.buildDetachedContext(commandBuffer, caster, tick, tps);

            // (1) The conflict, before anything is counted or parked: a press while the key is doing its
            // other job leaves no trace and does not disturb a press already waiting.
            if (policy.refuses(ctx))
            {
                CastTrace.log("press on '%s' REFUSED by policy '%s' at the press (conflict live); nothing counted, nothing parked", Inputs.name(event.input()), policy.id());
                event.denyPending();
                return;
            }

            ComponentType<EntityStore, MovementArbiter> arbiterType = MovementArbiter.getComponentType();
            MovementArbiter pending = arbiterType != null
                ? PendingAttach.attach(commandBuffer, caster, arbiterType, MovementArbiter::new, tick) : null;
            if (pending == null) return;

            // (2) Count it: the backstop for a key held while standing still, which never reports the
            // conflict. Past the allowance it stops without parking.
            int count = pending.countPress(button, tick, policy.memoryTicks(tps));
            if (policy.allowance() > 0 && count > policy.allowance())
            {
                CastTrace.log("press on '%s' REFUSED by policy '%s': train is %d, past the allowance of %d",
                    Inputs.name(event.input()), policy.id(), count, policy.allowance());
                event.denyPending();
                return;
            }

            boolean still = policy.isStill(ctx);
            pending.park(event.input(), event.fallbackInput(), event.button(), event.ability(), event.isFixed(),
                event.bar(), event.slot(), event.moveIndex(), event.inputHeld(), event.holdCredit(),
                event.direction(), policy.input(),
                tick, tick + policy.settleTicks(still, tps),
                // A still press is waiting for a flag to light, so it has no ladder.
                still ? 0 : policy.rungs());

            // (3) Remember the look: the cast is ticks away. No head, no aim written.
            if (policy.aims())
            {
                Vector3d look = Aim.direction(ctx);
                if (look != null) pending.takeAim((float) look.x, (float) look.y, (float) look.z);
            }

            CastTrace.log("press on '%s' PARKED by policy '%s' -> ability '%s' move %d; train %d, %s, verdict in %d ticks (+%d rungs)",
                Inputs.name(event.input()), policy.id(), event.ability(), event.moveIndex(), count,
                still ? "still" : "moving", policy.settleTicks(still, tps), still ? 0 : policy.rungs());
            event.denyPending();
        }
    }

    /**
     * Reaches the verdict on a parked press. Ticks every entity carrying a {@link MovementArbiter};
     * one with nothing parked costs a single check.
     */
    public static final class Settle extends EntityTickingSystem<EntityStore>
    {
        /** Resolved once, off the tick path. */
        private static final ComponentType<EntityStore, MovementArbiter> ARBITER_TYPE = MovementArbiter.getComponentType();
        private static final Query<EntityStore> QUERY = Archetype.of(ARBITER_TYPE);

        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            MovementArbiter pending = chunk.getComponent(entityIdx, ARBITER_TYPE);
            if (pending == null || !pending.hasPress()) return;

            long tick = store.getExternalData().getWorld().getTick();
            if (tick < pending.dueTick()) return;

            Ref<EntityStore> caster = chunk.getReferenceTo(entityIdx);

            InputPolicy policy = InputPolicyRegistry.of(pending.policyInput());
            // The policy was reloaded away: drop the press rather than honour a rule that no longer exists.
            if (policy == null)
            {
                pending.clearPress();
                return;
            }

            int tps = store.getExternalData().getWorld().getTps();
            AbilityContext ctx = AbilitySystems.buildDetachedContext(commandBuffer, caster, tick, tps);
            boolean conflicts = policy.refuses(ctx);

            // One rung: the moving branch steps while the conflict is up and falls through the tick it
            // drops, so the cast lands when the key comes up. A genuine hold runs out of rungs.
            if (conflicts && pending.extend(policy.pollTicks(tps))) return;

            // Final check: the conflict may have appeared since a stationary press, and a press stopped
            // at the allowance never replaced this one.
            if (conflicts || (policy.allowance() > 0 && pending.countAt(tick) > policy.allowance()))
            {
                CastTrace.log("parked press on '%s' DROPPED at the verdict: %s",
                    Inputs.name(pending.input()),
                    conflicts ? "the conflict is still live" : "the train ran past the allowance while it waited");
                pending.clearPress();
                return;
            }

            // A real press: forget the train so two deliberate presses in quick succession both fire.
            CastTrace.log("parked press on '%s' RELEASED after %d ticks -> ability '%s' move %d%s",
                Inputs.name(pending.input()), tick - pending.pressTick(), pending.ability(),
                pending.moveIndex(), pending.aimed() ? " (press-time aim)" : "");
            pending.clearCount();
            release(store, commandBuffer, caster, pending);
            pending.clearPress();
        }

        /**
         * Raises the waiting press as the cast it was decided to be (ability, move, direction, chord).
         * Only the gates are re-run, since a silence or a drained pool may have landed during the settle.
         */
        private static void release(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, MovementArbiter pending)
        {
            CastRequest request = new CastRequest(store, commandBuffer, caster, "Input", CastRequest.Purpose.ACTIVATE);
            request.setSettled(true)
                .setSlot(pending.slot())
                .setInput(pending.input())
                .setFallbackInput(pending.fallbackInput())
                .setButton(pending.button())
                .setInputHeld(pending.inputHeld())
                .setHoldCredit(pending.holdCredit())
                .setDirection(pending.direction());

            // Carried, not re-resolved, so a bar swap or stance change during the settle cannot redirect it.
            request.setAbility(pending.ability());
            if (pending.isFixed()) request.setFixed(true);
            else request.setBar(pending.bar());

            if (pending.moveIndex() >= 0) request.setMoveIndex(pending.moveIndex());
            if (pending.aimed())
                request.setTakenAim(new float[] { pending.aimX(), pending.aimY(), pending.aimZ() });

            AbilitySystems.activate(request);
        }
    }
}
