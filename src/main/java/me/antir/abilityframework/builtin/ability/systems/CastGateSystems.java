package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.dependency.SystemGroupDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.ability.api.events.CastRequest;
import me.antir.abilityframework.builtin.ability.components.AbilityBlockingComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.actions.resource.Costs;
import me.antir.abilityframework.builtin.ability.data.actions.resource.TagGate;
import me.antir.abilityframework.builtin.ability.data.cast.CastArbitration;
import me.antir.abilityframework.builtin.ability.data.cast.CastLanes;
import me.antir.abilityframework.builtin.ability.data.cast.CastRules;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.program.MoveBinds;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Set;

/**
 * The framework's own cast refusals, each an ordinary system in the gate group, so a host project's
 * gate is indistinguishable from these. A gate that applies only to entities carrying some component
 * declares it as its query and is never reached for anyone else ({@link BlockGate} is the pattern).
 *
 * @see CastRequest for the three stages and what each may do
 */
public final class CastGateSystems
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private CastGateSystems() {}

    /**
     * Installs the built-in gates. Must run after the module registered its components
     * ({@link BlockGate} resolves its type at construction).
     *
     * <p>Order matters: a {@code SystemDependency} on an unregistered class throws, so each gate names
     * the one before it and they are registered front to back.
     */
    public static void register(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new LoadoutResolve());
        entityRegistry.registerSystem(new MoveResolve());
        entityRegistry.registerSystem(new LearnedGate());
        entityRegistry.registerSystem(new ProgramGate());
        entityRegistry.registerSystem(new RulesGate());
        entityRegistry.registerSystem(new BlockGate());
        entityRegistry.registerSystem(new CooldownGate());
        entityRegistry.registerSystem(new CostGate());
        // Last and not a refusal: a press whose button is still in dispute is parked here, after every
        // real gate, so only a press that would cast pays the settle (PressGateSystems).
        entityRegistry.registerSystem(new PressGateSystems.PressGate());
    }

    // ======================== BASE ========================
    /**
     * Base for anything listening to a {@link CastRequest}, with a match-all query. Right for cost and
     * cooldown; a gate about a condition should narrow its query to that component instead.
     */
    public abstract static class CastRequestSystem extends EntityEventSystem<EntityStore, CastRequest>
    {
        protected CastRequestSystem()
        {
            super(CastRequest.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }
    }

    /** A Resolve-stage system: fills in or rewrites the request before any gate reads it. */
    public abstract static class ResolveSystem extends CastRequestSystem
    {
        @Override
        public SystemGroup<EntityStore> getGroup() {
            return AbilityModule.get().getResolveCastGroup();
        }
    }

    /** A Gate-stage system: may refuse the request, and runs after everything has been resolved. */
    public abstract static class GateSystem extends CastRequestSystem
    {
        @Override
        public SystemGroup<EntityStore> getGroup() {
            return AbilityModule.get().getGateCastGroup();
        }

        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemGroupDependency<>(Order.AFTER, AbilityModule.get().getResolveCastGroup()));
        }
    }

    // ======================== RESOLVE ========================
    /**
     * Turns a slot press into an ability id, for every source (so a possession or re-binding stance has
     * one place to rewrite the mapping). A request that already names its ability (a
     * {@link CastRequest#isFixed() fixed} weapon) is left alone.
     */
    public static final class LoadoutResolve extends ResolveSystem
    {
        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CastRequest event)
        {
            if (event.ability() != null || event.isFixed()) return;
            if (event.slot() < 0) return;

            AbilityKey ability = AbilityApi.resolveInputKey(commandBuffer, event.caster(), event.bar(), event.slot());
            // An empty slot denies silently. Unbound rather than a plain deny, so an interaction can
            // fall back for a key nothing claimed without stealing one a gate refused.
            if (ability.isNone()) event.denyUnbound("Loadout");
            else event.setAbility(ability);
        }
    }

    /**
     * Turns a button into one of the ability's moves, before any gate reads the request, so a probe and
     * a cast always test the same move. An ability with no bound moves returns on one length check.
     */
    public static final class MoveResolve extends ResolveSystem
    {
        @Override
        public Set<Dependency<EntityStore>> getDependencies()
        {
            // The ability must be known before its moves.
            return Set.of(new SystemDependency<EntityStore, LoadoutResolve>(Order.AFTER, LoadoutResolve.class));
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CastRequest event)
        {
            // Something already chose the move (a radial, script, NPC); nothing to guess.
            if (event.isMoveResolved() || event.isCancelled()) return;

            AbilityKey ability = event.ability();
            if (ability == null) return;

            // The caster's copy (mods add binds), through the buffer so a mod granted this tick counts.
            ProgramRegistry.Compiled compiled = AbilityPrograms.of(commandBuffer, store, event.caster(), ability);
            if (compiled == null) return;

            // No button (script, NPC): move 0, whatever the bind table holds.
            int input = event.input();
            if (input == Inputs.NONE) return;

            MoveBinds binds = compiled.binds();
            // A chord this ability declares no move for drops to the plain button before anything else
            // is read, so the chorded press behaves identically to the unmodified one.
            int plain = event.fallbackInput();
            if (plain != Inputs.NONE && plain != input && !binds.binds(input)) input = plain;

            // No binds: the press means the top-level Execute, unless the presser requires a bound move
            // (a button with a fallback must be able to tell "no answer" apart).
            if (binds.isEmpty())
            {
                if (event.requiresBoundMove()) event.denyUnbound("Move");
                else holdBack(event, compiled.execute());
                return;
            }

            // Settled, not just read: a stance whose While stopped holding is dropped before the press
            // resolves against it (the sweep usually gets there first).
            long tick = store.getExternalData().getWorld().getTick();
            int state = AbilityStates.settle(commandBuffer, event.caster(), ability, compiled,
                tick, store.getExternalData().getWorld().getTps());

            // Gated moves this caster has opened; zero with no row (an item-bound ability reaches
            // ungated moves only).
            long unlocked = MoveBinds.NOTHING_UNLOCKED;
            if (compiled.gates().gatedMask() != 0L)
            {
                AbilityStorageComponent storage = commandBuffer.getComponent(event.caster(), AbilityStorageComponent.getComponentType());
                LearnedAbility row = storage != null ? storage.getRow(ability) : null;
                if (row != null) unlocked = row.unlockedMoves();
            }

            // A throwaway context on an empty program (bind conditions run before there is a cast),
            // told which ability it is asking about so ability-scoped reads like "$Charge" resolve
            // against this technique's own group.
            AbilityContext bindCtx = AbilitySystems.buildContext(event, Program.EMPTY);
            bindCtx.cast().abilityId = compiled.abilityIndex();

            long stateBit = AbilityStates.bit(state);
            int move = binds.resolve(bindCtx, input, stateBit, unlocked);

            // The button meant a move that declines right now (other stance, unmet When): fall back to
            // the plain button so a rewritten press does not eat it. This is what separates a
            // put-down double tap from the Maximum double tap: by outcome.
            if (move < 0 && plain != Inputs.NONE && plain != input)
            {
                move = binds.resolve(bindCtx, plain, stateBit, unlocked);
                // Recorded so downstream readers (combo hint, trace) see the input actually used.
                if (move >= 0) event.setInput(plain);
            }

            // A button that means nothing in this stance is silent, like an empty slot.
            if (move < 0) event.denyUnbound("Move");
            else if (!holdBack(event, compiled.move(move))) event.setMoveIndex(move);
        }

        /**
         * Holds back a tap that reached a move only a hold can answer. Here because only this system
         * knows which move the press reached. The move index stays unset: a held-back press is not a
         * failed cast.
         *
         * @return whether the press was held back
         */
        private static boolean holdBack(@Nonnull CastRequest event, @Nullable Program program)
        {
            if (!event.isTap() || program == null || !program.wantsHold()) return false;
            event.denyHoldWanted();
            return true;
        }
    }

    // ======================== GATES ========================
    /**
     * "Do you know this, and is it switched on." Skipped for a fixed request (a staff fires for any
     * wielder). First of the gates, so "not learned" wins over "not enough energy".
     */
    public static final class LearnedGate extends GateSystem
    {
        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CastRequest event)
        {
            if (event.isFixed()) return;

            AbilityKey ability = event.ability();
            if (ability == null)
            {
                event.deny("Learned", null);
                return;
            }

            AbilityStorageComponent storage = commandBuffer.getComponent(event.caster(), AbilityStorageComponent.getComponentType());
            LearnedAbility row = storage != null ? storage.getRow(ability) : null;
            // Slots outlive unlearning, so the library is asked rather than trusted.
            if (row == null) event.deny("Learned", "not learned");
            else if (!row.isEnabled()) event.deny("Learned", "disabled");
        }
    }

    /**
     * "Is there anything to run at all", so later gates may assume a program. Logs only on real casts,
     * since a HUD probing a broken slot every frame would flood the log.
     */
    public static final class ProgramGate extends GateSystem
    {
        @Override
        public Set<Dependency<EntityStore>> getDependencies()
        {
            return Set.of(new SystemGroupDependency<>(Order.AFTER, AbilityModule.get().getResolveCastGroup()),
                new SystemDependency<EntityStore, LearnedGate>(Order.AFTER, LearnedGate.class));
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CastRequest event)
        {
            if (event.program() != null) return;

            if (!event.isProbe())
            {
                LOGGER.atWarning().log("ability: nothing compiled for '%s' move %d; the cast is refused",
                    event.abilityId(), event.moveIndex());
            }
            event.deny("Program", null);
        }
    }

    /**
     * The {@code Blocking} half of {@link CastRules}: is something the caster is already doing refusing
     * this. Queries {@link CastLanes#parkedAnyLane()}, so idle casters are never reached.
     *
     * <ul>
     * <li>Only the refusal ({@link CastArbitration.Verdict#blockedBy()}): a probe must not tear down a
     *     channel, and a later gate may still refuse. {@code AbilitySystems.activate} carries out the
     *     interrupts after every gate passes.</li>
     * <li>After {@link ProgramGate} (needs the compiled program), before {@link BlockGate} so the rule
     *     is what the player is told.</li>
     * </ul>
     */
    public static final class RulesGate extends GateSystem
    {
        @Override
        public Query<EntityStore> getQuery() {
            return CastLanes.parkedAnyLane();
        }

        @Override
        public Set<Dependency<EntityStore>> getDependencies()
        {
            return Set.of(new SystemDependency<EntityStore, ProgramGate>(Order.AFTER, ProgramGate.class));
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CastRequest event)
        {
            Program program = event.program();
            if (program == null) return;

            CastArbitration.Verdict verdict =
                CastArbitration.evaluate(commandBuffer, chunk.getReferenceTo(index), program);
            if (!verdict.blocked()) return;

            // Named by the refusing ability, which the player can act on. No remaining: a rule ends
            // when the running cast ends.
            event.deny("Rules", verdict.blockedBy().id());
        }
    }

    /**
     * "Is something holding this shut": a silence, a domain, a stance. Queries
     * {@link AbilityBlockingComponent}, so unblocked entities are never reached. Needs only the
     * program's ability key, so it runs before the cooldown and cost gates.
     */
    public static final class BlockGate extends GateSystem
    {
        private static final ComponentType<EntityStore, AbilityBlockingComponent> BLOCKING_COMPONENT_TYPE = AbilityBlockingComponent.getComponentType();
        private static final Query<EntityStore> QUERY = Archetype.of(BLOCKING_COMPONENT_TYPE);

        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Override
        public Set<Dependency<EntityStore>> getDependencies()
        {
            return Set.of(new SystemDependency<EntityStore, RulesGate>(Order.AFTER, RulesGate.class));
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CastRequest event)
        {
            Program program = event.program();
            if (program == null) return;

            AbilityBlockingComponent blocks = chunk.getComponent(index, BLOCKING_COMPONENT_TYPE);
            if (blocks == null) return;

            long tick = store.getExternalData().getWorld().getTick();
            // The tps lets a restored row turn its saved seconds back into a deadline.
            AbilityBlockingComponent.Row row = blocks.blocking(program.key(), tick,
                store.getExternalData().getWorld().getTps());
            if (row != null)
            {
                // Reported like a cooldown; an indefinite block says 0.
                event.setRemaining(row.remaining(tick));
                event.deny("Blocked", row.source());
                return;
            }

            // All rows lapsed: remove the component, on real casts only (a probe commits nothing).
            if (event.isProbe() || !blocks.sweep(tick) || !blocks.isEmpty()) return;

            // tryRemove: a removal already queued in this buffer is invisible to this read.
            commandBuffer.tryRemoveComponent(chunk.getReferenceTo(index), BLOCKING_COMPONENT_TYPE);
        }
    }

    /**
     * The shared tag cooldown rows an ability never mentions ({@link TagGate}). Before {@link CostGate}
     * so a burnout lockout is what the player is told.
     */
    public static final class CooldownGate extends GateSystem
    {
        @Override
        public Set<Dependency<EntityStore>> getDependencies()
        {
            return Set.of(new SystemGroupDependency<>(Order.AFTER, AbilityModule.get().getResolveCastGroup()),
                new SystemDependency<EntityStore, BlockGate>(Order.AFTER, BlockGate.class));
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CastRequest event)
        {
            Program program = event.program();
            // Before forcing a context: an untagged ability cannot match a tag row.
            if (program == null || program.tags().isEmpty()) return;

            AbilityContext ctx = event.context();
            if (ctx == null) return;

            if (!TagGate.INSTANCE.check(ctx))
            {
                event.setRemaining(TagGate.remaining(ctx, event.program()));
                event.deny("Cooldown", ctx.blocked != null ? ctx.blocked : TagGate.INSTANCE.describe());
            }
        }
    }

    /**
     * Everything the cast could reach and must be able to pay for: the same {@code ICost} objects,
     * checked in the context the program will run in. Includes costs deep in action lists, so an
     * unaffordable upkeep refuses at the start. Nothing is paid here.
     */
    public static final class CostGate extends GateSystem
    {
        @Override
        public Set<Dependency<EntityStore>> getDependencies()
        {
            // Last: "short of energy" is only useful once nothing else refuses.
            return Set.of(new SystemGroupDependency<>(Order.AFTER, AbilityModule.get().getResolveCastGroup()),
                new SystemDependency<EntityStore, CooldownGate>(Order.AFTER, CooldownGate.class));
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CastRequest event)
        {
            Program program = event.program();
            // No declared resources: skip forcing a context.
            if (program == null || program.requirements().length == 0) return;

            AbilityContext ctx = event.context();
            if (ctx == null) return;

            if (!Costs.checkAll(ctx, program.requirements())) event.deny("Cost", ctx.blocked);
        }
    }
}
