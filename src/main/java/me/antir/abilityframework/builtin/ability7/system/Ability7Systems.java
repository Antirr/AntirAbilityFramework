package me.antir.abilityframework.builtin.ability7.system;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.WorldEventSystem;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.protocol.MovementStates;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledEntity;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.component.OwnedParts;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.component.StatusSet;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.Bake;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;
import me.antir.abilityframework.builtin.ability7.runtime.Flush;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;
import me.antir.abilityframework.builtin.ability7.runtime.OwnedApi;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Structure;
import me.antir.abilityframework.builtin.ability.systems.StructureSystems;
import me.antir.abilityframework.builtin.ability7.ui.ChargeHud;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.Set;

/**
 * The fused framework's systems (D10), in their fixed order:
 * {@code Bake → CastTick → OwnedLifecycle → Every → Motion → Area → Flush}.
 */
public final class Ability7Systems
{
    private Ability7Systems() {}

    private static long now(Store<EntityStore> store) {
        return store.getExternalData().getWorld().getTick();
    }

    // ======================== BAKE ========================
    /** Dirty instances only; a clean set costs two int compares. */
    public static final class BakeSystem extends EntityTickingSystem<EntityStore>
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Ability7.abilitySetType();
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            AbilitySet set = chunk.getComponent(index, Ability7.abilitySetType());
            if (set == null) return;
            Bake.bake(set);
            CastState cast = commandBuffer.getComponent(chunk.getReferenceTo(index), Ability7.castStateType());
            if (cast != null && grounded(commandBuffer, chunk.getReferenceTo(index))) cast.groundTick = now(store);
            Casts.upkeep(set, now(store), Math.max(1, store.getExternalData().getWorld().getTps()));
        }
    }

    /** On ground, climbing or swimming: what AirTime counts from. */
    static boolean grounded(CommandBuffer<EntityStore> access, Ref<EntityStore> ref)
    {
        MovementStatesComponent c = access.getComponent(ref, MovementStatesComponent.getComponentType());
        MovementStates m = c != null ? c.getMovementStates() : null;
        return m == null || m.onGround || m.climbing || m.swimming;
    }

    // ======================== CASTS ========================
    /** Active lanes only: phase timeouts, stage advance, lost-chain watchdog, death. */
    public static final class CastTickSystem extends EntityTickingSystem<EntityStore>
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Query.and(Ability7.castStateType(), Ability7.abilitySetType());
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemDependency<>(Order.AFTER, BakeSystem.class));
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            CastState cast = chunk.getComponent(index, Ability7.castStateType());
            if (cast == null || (!cast.needsTick() && !cast.hudShown)) return;
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            AbilitySet set = chunk.getComponent(index, Ability7.abilitySetType());
            if (cast.pending.active) Casts.settle(store, commandBuffer, ref, cast, now(store));
            if (commandBuffer.getComponent(ref, DeathComponent.getComponentType()) != null)
            {
                Casts.endAll(store, commandBuffer, ref, EndReason.Died);
                return;
            }
            long now = now(store);
            for (int lane = 0; lane < CastState.LANES; lane++)
            {
                CastState.Lane l = cast.lane(lane);
                if (l.idle()) continue;
                if (l.phase == CastState.CHARGE || l.phase == CastState.ACTIVE || now >= l.nextWakeTick)
                    Casts.tick(store, commandBuffer, ref, set, cast, lane, now);
            }
            charge(commandBuffer, ref, set, cast, now);
        }

        /** The charge HUD for a player: the main lane's charge, else the parallel one's, else hidden; a move with {@code Charge.Hud: false} shows none. */
        private static void charge(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, AbilitySet set, CastState cast, long now)
        {
            CastState.Lane shown = null;
            for (CastState.Lane l : cast.lanes)
            {
                if (shown != null || l.phase != CastState.CHARGE) continue;
                CompiledMove m = Casts.activeMove(set, l);
                if (m != null && m.chargeHud && l.charging) shown = l;
            }
            // A host drawing charges itself (ChargeHud.setHostDrawn) keeps this bar down.
            if (ChargeHud.hostDrawn()) shown = null;
            if (shown == null && !cast.hudShown) return;
            CompiledMove move = shown != null ? Casts.activeMove(set, shown) : null;
            ChargeHud.update(commandBuffer, ref, shown, move, now);
            cast.hudShown = shown != null;
        }
    }

    // ======================== OWNED LIFECYCLE ========================
    /** Lifetime, owner loss, death, and the end funnel's second half: hooks, roster, removal. */
    public static final class OwnedLifecycleSystem extends EntityTickingSystem<EntityStore>
    {
        /** Sent to an entity the first tick its {@code Structure} stands finished. */
        static final int BUILT = Symbols.intern("Built");

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Ability7.ownedType();
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemDependency<>(Order.AFTER, CastTickSystem.class));
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Owned o = chunk.getComponent(index, Ability7.ownedType());
            if (o == null || o.ended || o.def == null) return;
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            long now = now(store);
            A7World world = store.getResource(Ability7.worldType());

            if (o.pendingSpawnHooks)
            {
                o.pendingSpawnHooks = false;
                EffectContext ctx = world.acquire().entityFrame(store, commandBuffer, ref, o);
                try
                {
                    if (o.def.lifetime != null)
                    {
                        float life = o.def.lifetime.eval(ctx);
                        o.endTick = life > 0f ? now + Math.max(1L, ctx.ticks(life)) : Long.MAX_VALUE;
                    }
                    o.def.onSpawn.run(ctx);
                    int born = Math.min(o.state, o.def.states.length - 1);
                    if (born >= 0 && !o.ended && !o.def.onEnterState[born].isEmpty()) o.def.onEnterState[born].run(ctx);
                }
                finally
                {
                    world.release(ctx);
                }
            }

            boolean dead = commandBuffer.getComponent(ref, DeathComponent.getComponentType()) != null;
            if (o.pendingEnd < 0)
            {
                if (dead) o.pendingEnd = EndReason.Killed.ordinal();
                else if (o.token != null && o.token.killed() != null) o.pendingEnd = o.token.killed().ordinal();
                else if ((o.ownerRef == null || !o.ownerRef.isValid()) && !awaitOwner(store, commandBuffer, world, ref, o, now))
                    o.pendingEnd = EndReason.OwnerLost.ordinal();
                else if (o.away)
                {
                    // Frozen for its owner: only a clash can still take it, by draining its pool dry.
                    if (o.def.hasPool() && drained(commandBuffer, ref, now, store)) o.pendingEnd = EndReason.Depleted.ordinal();
                    else
                    {
                        if (o.def.persist) remember(commandBuffer, ref, o, now, store);
                        return;
                    }
                }
                else if (o.def.endOnOwnerDeath && commandBuffer.getComponent(o.ownerRef, DeathComponent.getComponentType()) != null)
                    o.pendingEnd = EndReason.OwnerLost.ordinal();
                else if (now >= o.endTick) o.pendingEnd = EndReason.Expired.ordinal();
                else if (o.def.hasPool() && drained(commandBuffer, ref, now, store)) o.pendingEnd = EndReason.Depleted.ordinal();
                else
                {
                    if (o.def.vars != null && o.def.vars.anyDecay) decayVars(o, now, Math.max(1, store.getExternalData().getWorld().getTps()));
                    if (o.def.structure != null && !o.builtSent) built(commandBuffer, world, ref, o);
                    if (o.def.persist && (now + ref.getIndex()) % REMEMBER_TICKS == 0) remember(commandBuffer, ref, o, now, store);
                    return;
                }
            }
            finish(store, commandBuffer, world, ref, o, EndReason.of(o.pendingEnd), dead);
        }

        /** Sent to an entity whose owner came back to it (after a logout, an unload or a restart). */
        static final int RESUMED = Symbols.intern("Resumed");

        /** How often a persisted entity refreshes what a save writes: a save is at most this stale. */
        private static final int REMEMBER_TICKS = 20;

        /**
         * Its owner's ref is gone without a death. An entity authored to wait ({@code OwnerAway: Wait}, or {@code Host}
         * and the host says so) freezes (its life and pool stop) and looks for its owner by UUID every few ticks, for up
         * to {@code OwnerAwaySeconds} of ticking world time; found, it rejoins their roster and hears {@code On.Resumed}.
         *
         * @return true while it waits or has just resumed; false when it should end (OwnerLost)
         */
        private static boolean awaitOwner(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, A7World world,
                                          Ref<EntityStore> ref, Owned o, long now)
        {
            CompiledEntity.OwnerAway policy = o.def.ownerAway;
            boolean waits = policy == CompiledEntity.OwnerAway.WAIT
                || policy == CompiledEntity.OwnerAway.HOST && Ability7.extensions().waitsForOwner(o);
            if (!waits || o.ownerUuid == null) return false;
            int tps = Math.max(1, store.getExternalData().getWorld().getTps());
            if (o.awayTicks % 10 == 0)
            {
                Ref<EntityStore> back = store.getExternalData().getRefFromUUID(o.ownerUuid);
                if (back != null && back.isValid())
                {
                    resume(commandBuffer, world, ref, o, back);
                    return true;
                }
            }
            if (o.awayTicks > (long) (o.def.ownerAwaySeconds * tps)) return false;
            o.away = true;
            o.awayTicks++;
            // Time stands still for it: no expiry, no upkeep, while there is nobody to pay it.
            if (o.endTick != Long.MAX_VALUE) o.endTick++;
            OwnedParts.Pool pool = commandBuffer.getComponent(ref, Ability7.poolType());
            if (pool != null) pool.anchor++;
            return true;
        }

        private static void resume(CommandBuffer<EntityStore> commandBuffer, A7World world, Ref<EntityStore> ref, Owned o, Ref<EntityStore> owner)
        {
            o.ownerRef = owner;
            o.away = false;
            o.awayTicks = 0;
            OwnedRoster roster = commandBuffer.getComponent(owner, Ability7.rosterType());
            if (roster == null)
            {
                roster = new OwnedRoster();
                commandBuffer.addComponent(owner, Ability7.rosterType(), roster);
            }
            if (!roster.contains(ref)) roster.add(ref, o.group);
            Flush.rosterChanged(commandBuffer, owner);
            world.send(ref, ref, RESUMED);
        }

        /** What a save writes, made fresh: relative life and age (the world tick restarts every launch), the pool settled. */
        private static void remember(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, Owned o, long now, Store<EntityStore> store)
        {
            o.lifeLeft = o.endTick == Long.MAX_VALUE ? -1L : Math.max(0L, o.endTick - now);
            o.age = Math.max(0L, now - o.birthTick);
            OwnedParts.Pool pool = commandBuffer.getComponent(ref, Ability7.poolType());
            if (pool != null) pool.settle(now, Math.max(1, store.getExternalData().getWorld().getTps()));
        }

        private static boolean drained(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, long now, Store<EntityStore> store)
        {
            OwnedParts.Pool pool = commandBuffer.getComponent(ref, Ability7.poolType());
            return pool != null && pool.empty(now, Math.max(1, store.getExternalData().getWorld().getTps()));
        }

        /** The first tick its structure stands finished: {@code On.Built}, once. */
        private static void built(CommandBuffer<EntityStore> commandBuffer, A7World world, Ref<EntityStore> ref, Owned o)
        {
            Structure structure = commandBuffer.getComponent(ref, Structure.getComponentType());
            if (structure == null || structure.phase == Structure.BUILDING) return;
            structure.built = true;
            o.builtSent = true;
            world.send(ref, ref, BUILT);
        }

        /**
         * An entity's vars drift back toward their initial value once {@code DecayDelay} has passed since
         * they were last written (an orb's chant fading while nobody feeds it), as an ability's do.
         */
        private static void decayVars(Owned o, long now, int tps)
        {
            var table = o.def.vars;
            if (o.varTouched == null || o.varTouched.length != o.vars.length) o.varTouched = new long[o.vars.length];
            for (int v = 0; v < o.vars.length && v < table.size(); v++)
            {
                float rate = table.decay[v], target = table.initial[v], x = o.vars[v];
                if (rate <= 0f || x == target) continue;
                long from = Math.max(o.varTouched[v], o.birthTick);
                if (now < from + Math.round(table.decayDelay[v] * tps)) continue;
                float step = rate / tps;
                o.vars[v] = x > target ? Math.max(target, x - step) : Math.min(target, x + step);
            }
        }

        private static void finish(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, A7World world,
                                   Ref<EntityStore> ref, Owned o, EndReason reason, boolean dead)
        {
            o.ended = true;
            world.blocks.released(ref);
            CompiledEntity def = o.def;
            EffectContext ctx = world.acquire().entityFrame(store, commandBuffer, ref, o);
            try
            {
                // Everyone still inside leaves with it, so what OnEnter put on them comes off.
                if (def.hasArea() && !def.areaLeave.isEmpty())
                {
                    OwnedParts.Area area = commandBuffer.getComponent(ref, Ability7.areaType());
                    if (area != null && area.count > 0)
                    {
                        ctx.clearTargets();
                        for (int i = 0; i < area.count; i++)
                        {
                            if (area.inside[i] != null && area.inside[i].isValid()) ctx.addTarget(area.inside[i]);
                        }
                        area.count = 0;
                        if (ctx.targetCount() > 0) def.areaLeave.runPreselected(ctx);
                        ctx.clearTargets();
                    }
                }
                Hook specific = def.onEnd[reason.ordinal()];
                if (specific == null) specific = reason.isSuccess() ? def.onEndSuccess : def.onEndCancel;
                specific.run(ctx);
                def.onEndAny.run(ctx);
                if (ctx.instance != null)
                {
                    Ref<EntityStore>[] refs = ctx.instance.refs;
                    for (int i = 0; i < refs.length; i++)
                    {
                        if (OwnedRoster.same(refs[i], ref)) refs[i] = null;
                    }
                }
            }
            finally
            {
                world.release(ctx);
            }
            if (o.ownerRef != null && o.ownerRef.isValid())
            {
                OwnedRoster roster = commandBuffer.getComponent(o.ownerRef, Ability7.rosterType());
                if (roster != null) roster.remove(ref);
                Flush.rosterChanged(commandBuffer, o.ownerRef);
            }
            Casts.leave(store, commandBuffer, o);
            // A structure that gives its blocks back collapses first; StructureSystems removes the entity when
            // the last of them is back (the carrier hook below).
            if (def.structure != null && def.structure.definition.restores())
            {
                Structure structure = commandBuffer.getComponent(ref, Structure.getComponentType());
                if (structure != null)
                {
                    StructureSystems.beginClear(structure, def.structure.definition, Math.max(1, store.getExternalData().getWorld().getTps()));
                    if (StructureSystems.isClearing(structure)) return;
                }
            }
            // A killed NPC body is the engine's to remove; everything else we remove ourselves.
            if (!dead) commandBuffer.removeEntity(ref, RemoveReason.REMOVE);
        }
    }

    /** Lets {@link StructureSystems} remove an owned entity whose collapse it has just finished. */
    public static boolean structureCarrierEnded(ArchetypeChunk<EntityStore> chunk, int index)
    {
        if (Ability7.ownedType() == null) return false;
        Owned o = chunk.getComponent(index, Ability7.ownedType());
        return o != null && o.ended;
    }

    /**
     * An owned entity removed without our end funnel (the engine removing a projectile on its hit, an
     * unload) still leaves its cast, so the cast can settle. One that went through the funnel left already.
     */
    public static final class OwnedRemovalSystem extends RefSystem<EntityStore>
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Ability7.ownedType();
        }

        /**
         * A {@code Persist} entity coming off disk: its definition, ability, group and state are names until now, its
         * timers, motion and area were never saved, and its owner is somebody to find again (the lifecycle's owner-away
         * wait does that, by UUID). An entity whose file is gone is removed, its structure given back.
         */
        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason, @Nonnull Store<EntityStore> store,
                                  @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Owned o = store.getComponent(ref, Ability7.ownedType());
            if (o == null || !o.loaded) return;
            o.loaded = false;
            long now = now(store);
            int tps = Math.max(1, store.getExternalData().getWorld().getTps());
            var entities = me.antir.abilityframework.builtin.ability7.asset.A7EntityAsset.getAssetMap();
            int index = o.savedEntity != null && entities != null ? entities.getIndex(o.savedEntity) : -1;
            CompiledEntity def = index >= 0 ? Ability7.definitions().entity(index) : null;
            if (def == null || !def.persist)
            {
                Casts.trace("a saved owned entity '%s' no longer persists; removed", o.savedEntity);
                commandBuffer.tryRemoveEntity(ref, RemoveReason.REMOVE);
                return;
            }
            o.def = def;
            o.entityIndex = def.index;
            o.labelMask = def.labelMask;
            var abilities = me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset.getAssetMap();
            o.abilityIndex = o.savedAbility != null && abilities != null ? Math.max(-1, abilities.getIndex(o.savedAbility)) : -1;
            o.group = o.savedGroup != null ? Symbols.intern(o.savedGroup) : Symbols.intern(def.id);
            int state = o.savedState != null ? def.stateIndex(o.savedState) : -1;
            o.state = state >= 0 ? state : def.defaultState;
            if (o.vars.length != def.varInitial.length) o.vars = java.util.Arrays.copyOf(o.vars, def.varInitial.length);
            if (o.params.length != def.paramNames.length) o.params = java.util.Arrays.copyOf(o.params, def.paramNames.length);
            o.birthTick = now - o.age;
            o.endTick = o.lifeLeft < 0 ? Long.MAX_VALUE : now + Math.max(1L, o.lifeLeft);
            o.ownerRef = null;
            o.away = false;
            o.awayTicks = 0;
            o.moveIndex = -1;

            OwnedParts.Pool pool = store.getComponent(ref, Ability7.poolType());
            if (pool != null) pool.anchor = now;
            // Saved after its end ran but before its collapse began (or finished): the collapse goes on, and the last
            // block back removes it, as it would have.
            Structure standing = store.getComponent(ref, Structure.getComponentType());
            if (o.ended && standing != null && def.structure != null && def.structure.definition.restores())
                StructureSystems.beginClear(standing, def.structure.definition, tps);
            else if (o.ended)
            {
                commandBuffer.tryRemoveEntity(ref, RemoveReason.REMOVE);
                return;
            }
            if (def.hasTimers())
            {
                OwnedParts.Timers timers = new OwnedParts.Timers();
                timers.next = new long[def.maxTimers];
                commandBuffer.addComponent(ref, Ability7.timersType(), timers);
            }
            if (def.hasMotion()) commandBuffer.addComponent(ref, Ability7.motionType(), new OwnedParts.Motion());
            if (def.hasArea())
            {
                commandBuffer.addComponent(ref, Ability7.areaType(), new OwnedParts.Area());
                store.getResource(Ability7.worldType()).areaHolders.add(ref);
            }
            Casts.trace("resumed saved %s (%s left, owner %s)", def.id, o.lifeLeft < 0 ? "no lifetime" : (o.lifeLeft / tps) + "s", o.ownerUuid);
        }

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason, @Nonnull Store<EntityStore> store,
                                   @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Owned o = store.getComponent(ref, Ability7.ownedType());
            if (o != null) Casts.leave(store, commandBuffer, o);
            // Unloaded with blocks still out: a Persist entity comes back with its chunk, every other one never does, so
            // its blocks are given back now, all at once. Any other removal is StructureSystems.Restore's.
            if (reason != RemoveReason.UNLOAD || o == null || o.def == null || o.def.persist) return;
            Structure structure = store.getComponent(ref, Structure.getComponentType());
            if (structure != null && structure.phase != Structure.DONE && !structure.ledger.isEmpty())
            {
                var world = store.getExternalData().getWorld();
                structure.ledger.restore(world, com.hypixel.hytale.server.core.universe.world.SetBlockSettings.NO_SEND_PARTICLES);
                structure.ledger.unclaim();
                structure.phase = Structure.DONE;
            }
        }
    }

    // ======================== EVERY ========================
    /** One int compare per timer. Timers whose interval reads params re-evaluate it each firing. */
    public static final class EverySystem extends EntityTickingSystem<EntityStore>
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Query.and(Ability7.ownedType(), Ability7.timersType());
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemDependency<>(Order.AFTER, OwnedLifecycleSystem.class));
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Owned o = chunk.getComponent(index, Ability7.ownedType());
            OwnedParts.Timers timers = chunk.getComponent(index, Ability7.timersType());
            if (o == null || timers == null || !o.live() || o.away || o.def == null) return;
            CompiledEntity def = o.def;
            int state = Math.min(Math.max(o.state, 0), def.everyInterval.length - 1);
            Expr[] intervals = def.everyInterval[state];
            Hook[] hooks = def.everyHook[state];
            int n = intervals.length;
            if (timers.next.length < n) timers.next = java.util.Arrays.copyOf(timers.next, n);
            long now = now(store);

            boolean due = false;
            for (int i = 0; i < n; i++) due |= timers.next[i] <= now;
            if (!due) return;

            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            A7World world = store.getResource(Ability7.worldType());
            EffectContext ctx = world.acquire().entityFrame(store, commandBuffer, ref, o);
            try
            {
                for (int i = 0; i < n && o.live(); i++)
                {
                    if (o.state != state) break;
                    long interval = Math.max(1L, ctx.ticks(intervals[i].eval(ctx)));
                    if (timers.next[i] == 0L)
                    {
                        // First sight: start the clock, do not fire on spawn.
                        timers.next[i] = now + interval;
                        continue;
                    }
                    if (timers.next[i] > now) continue;
                    hooks[i].run(ctx);
                    // A hook that changed state restarted the timers for the new state; leave them be.
                    if (o.state != state) break;
                    timers.next[i] = now + interval;
                }
            }
            finally
            {
                world.release(ctx);
            }
        }
    }

    // ======================== MOTION ========================
    /** Still, Follow (the owner's look), Travel (a heading), Drift (wander). Moves the transform directly. */
    public static final class MotionSystem extends EntityTickingSystem<EntityStore>
    {
        /** The event a Travel with {@code Impact} sends itself when it meets a block. */
        static final int IMPACT = Symbols.intern("Impact");

        private final Vector3d pos = new Vector3d();
        private final Vector3d look = new Vector3d();

        /**
         * Walks the step from {@code from} to {@code to} in half-block samples; on the first solid block,
         * leaves {@code to} at the last free sample and answers true.
         */
        private static boolean impact(Store<EntityStore> store, Vector3d from, Vector3d to)
        {
            var world = store.getExternalData().getWorld();
            double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            int steps = Math.max(1, (int) Math.ceil(len / 0.5));
            double px = from.x, py = from.y, pz = from.z;
            for (int i = 1; i <= steps; i++)
            {
                double f = i / (double) steps;
                double x = from.x + dx * f, y = from.y + dy * f, z = from.z + dz * f;
                if (Blocks.isSolid(world, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)))
                {
                    to.set(px, py, pz);
                    return true;
                }
                px = x;
                py = y;
                pz = z;
            }
            return false;
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Query.and(Ability7.ownedType(), Ability7.motionType(), TransformComponent.getComponentType());
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemDependency<>(Order.AFTER, EverySystem.class));
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Owned o = chunk.getComponent(index, Ability7.ownedType());
            OwnedParts.Motion m = chunk.getComponent(index, Ability7.motionType());
            TransformComponent t = chunk.getComponent(index, TransformComponent.getComponentType());
            if (o == null || m == null || t == null || !o.live() || o.away || o.def == null || o.def.motionByState == null) return;
            CompiledEntity.Motion spec = o.def.motionByState[Math.min(o.state, o.def.motionByState.length - 1)];
            if (spec.kind() == CompiledEntity.MotionKind.STILL) return;

            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            A7World world = store.getResource(Ability7.worldType());
            EffectContext ctx = world.acquire().entityFrame(store, commandBuffer, ref, o);
            try
            {
                Vector3d at = t.getPosition();
                switch (spec.kind())
                {
                    case FOLLOW ->
                    {
                        if (!ctx.position(o.ownerRef, pos) || !ctx.facing(o.ownerRef, look)) return;
                        float d = spec.distance().eval(ctx), h = spec.height().eval(ctx), side = spec.side().eval(ctx);
                        double hx = look.x, hz = look.z, hl = Math.sqrt(hx * hx + hz * hz);
                        if (hl > 1e-4)
                        {
                            hx /= hl;
                            hz /= hl;
                        }
                        double tx = pos.x + look.x * d - hz * side, ty = pos.y + h + look.y * d, tz = pos.z + look.z * d + hx * side;
                        float k = spec.snap() <= 0f ? 1f : Math.min(1f, spec.snap());
                        if (spec.station() && !m.placed) k = 1f;
                        m.placed = true;
                        double sx = (tx - at.x) * k, sy = (ty - at.y) * k, sz = (tz - at.z) * k;
                        // Rate: never closes faster than this, so a station that jumps (a rung of a ladder) is drifted to.
                        if (spec.rate() != null && k < 1f || spec.rate() != null && spec.station() && m.sweepX != 0f)
                        {
                            double cap = Math.max(0.0, spec.rate().eval(ctx)) * dt, len = Math.sqrt(sx * sx + sy * sy + sz * sz);
                            if (len > cap && len > 1e-6)
                            {
                                double f = cap / len;
                                sx *= f;
                                sy *= f;
                                sz *= f;
                            }
                        }
                        float inv = dt > 0f ? 1f / dt : 0f;
                        m.sweepX = (float) (sx * inv);
                        m.sweepY = (float) (sy * inv);
                        m.sweepZ = (float) (sz * inv);
                        pos.set(at.x + sx, at.y + sy, at.z + sz);
                        t.setPosition(pos);
                    }
                    case COAST ->
                    {
                        if (!m.coasting)
                        {
                            // Leaves with the swing it was released on: the sweep times Scale, within the bounds.
                            m.coasting = true;
                            double vx = m.sweepX * spec.scale().eval(ctx), vy = m.sweepY * spec.scale().eval(ctx), vz = m.sweepZ * spec.scale().eval(ctx);
                            double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
                            double lo = spec.minSpeed().eval(ctx), hi = spec.maxSpeed().eval(ctx);
                            if (speed < lo || speed < 1e-4) vx = vy = vz = 0;
                            else
                            {
                                if (spec.compass())
                                {
                                    // Squared to the nearest of eight headings, the vertical kept.
                                    double flat = Math.sqrt(vx * vx + vz * vz);
                                    double a = Math.round(Math.atan2(vz, vx) / (Math.PI / 4)) * (Math.PI / 4);
                                    vx = Math.cos(a) * flat;
                                    vz = Math.sin(a) * flat;
                                }
                                if (speed > hi && hi > 0)
                                {
                                    double f = hi / speed;
                                    vx *= f;
                                    vy *= f;
                                    vz *= f;
                                }
                            }
                            m.coastX = (float) vx;
                            m.coastY = (float) vy;
                            m.coastZ = (float) vz;
                        }
                        if (m.stopped || (m.coastX == 0f && m.coastY == 0f && m.coastZ == 0f && spec.gravity().eval(ctx) == 0f)) return;
                        m.coastY -= spec.gravity().eval(ctx) * dt;
                        pos.set(at.x + m.coastX * dt, at.y + m.coastY * dt, at.z + m.coastZ * dt);
                        if (spec.impact() && impact(store, at, pos))
                        {
                            m.stopped = true;
                            t.setPosition(pos);
                            Hook h = o.def.on(o.state, IMPACT);
                            if (h != null) world.send(ref, ref, IMPACT);
                            else OwnedApi.end(commandBuffer, ref, EndReason.Completed);
                            return;
                        }
                        t.setPosition(pos);
                    }
                    case TRAVEL ->
                    {
                        if (m.stopped) return;
                        float speed = spec.speed().eval(ctx);
                        m.velY -= spec.gravity().eval(ctx) * dt;
                        pos.set(at.x + o.dirX * speed * dt, at.y + o.dirY * speed * dt + m.velY * dt, at.z + o.dirZ * speed * dt);
                        if (spec.impact() && impact(store, at, pos))
                        {
                            m.stopped = true;
                            t.setPosition(pos);
                            Hook h = o.def.on(o.state, IMPACT);
                            if (h != null) world.send(ref, ref, IMPACT);
                            else OwnedApi.end(commandBuffer, ref, EndReason.Completed);
                            return;
                        }
                        t.setPosition(pos);
                    }
                    case ORBIT ->
                    {
                        // Off the owner's feet, not its head, so the ring does not swing as it looks round. The
                        // angle runs on the world clock (members stay in step). Each member of the owner's group
                        // holds an even slot, its rank in spawn order over the live count, so N of them sit 1/N
                        // of a turn apart and re-space when one comes or goes; Snap eases it to the new slot.
                        Ref<EntityStore> centre = spec.aroundLatched() ? o.latched : o.ownerRef;
                        if (!ctx.position(centre, pos)) return;
                        OwnedRoster roster = o.ownerRef != null && o.ownerRef.isValid() ? ctx.access.getComponent(o.ownerRef, Ability7.rosterType()) : null;
                        int rank = roster != null ? roster.liveRank(ref, o.group, ctx.access) : -1;
                        int members = roster != null ? roster.liveCount(o.group, ctx.access) : 0;
                        double turns = rank >= 0 && members > 0 ? rank / (double) members : (ref.getIndex() * 0.6180339887498949) % 1.0;
                        float period = spec.speed().eval(ctx);
                        if (period > 0f) turns += (now(store) / (double) Math.max(1, ctx.tps)) / period;
                        double angle = turns * 2.0 * Math.PI, r = spec.distance().eval(ctx);
                        double tx = pos.x + Math.cos(angle) * r, ty = pos.y + spec.height().eval(ctx), tz = pos.z + Math.sin(angle) * r;
                        float k = spec.snap() <= 0f ? 1f : Math.min(1f, spec.snap());
                        double sx = (tx - at.x) * k, sy = (ty - at.y) * k, sz = (tz - at.z) * k;
                        float inv = dt > 0f ? 1f / dt : 0f;
                        m.sweepX = (float) (sx * inv);
                        m.sweepY = (float) (sy * inv);
                        m.sweepZ = (float) (sz * inv);
                        pos.set(at.x + sx, at.y + sy, at.z + sz);
                        t.setPosition(pos);
                    }
                    case DRIFT ->
                    {
                        long now = now(store);
                        if (now >= m.nextDriftTick)
                        {
                            double a = ctx.random() * Math.PI * 2;
                            m.driftX = (float) Math.cos(a);
                            m.driftZ = (float) Math.sin(a);
                            m.nextDriftTick = now + 20 + (long) (ctx.random() * 40);
                        }
                        float speed = spec.speed().eval(ctx);
                        pos.set(at.x + m.driftX * speed * dt, at.y, at.z + m.driftZ * speed * dt);
                        t.setPosition(pos);
                    }
                    default -> {}
                }
            }
            finally
            {
                world.release(ctx);
            }
        }
    }

    // ======================== AREA ========================
    /** Enter and leave, checked every few ticks against the engine's spatial structure. */
    public static final class AreaSystem extends EntityTickingSystem<EntityStore>
    {
        private static final int CHECK_TICKS = 5;

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Query.and(Ability7.ownedType(), Ability7.areaType());
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemDependency<>(Order.AFTER, MotionSystem.class));
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Owned o = chunk.getComponent(index, Ability7.ownedType());
            OwnedParts.Area area = chunk.getComponent(index, Ability7.areaType());
            if (o == null || area == null || !o.live() || o.away || o.def == null || o.def.areaRadius == null) return;
            long now = now(store);
            if (now < area.nextCheckTick) return;
            area.nextCheckTick = now + CHECK_TICKS;
            AreaScan.scan(store, commandBuffer, chunk.getReferenceTo(index), o, area);
        }
    }

    // ======================== STATUS ========================
    /**
     * Expired statuses drop off once a second; reads already ignore them. Each entity sweeps on its own
     * tick of the second (by entity index), so a crowd's sweeps spread out instead of landing together.
     */
    public static final class StatusSweepSystem extends EntityTickingSystem<EntityStore>
    {
        private static final int SWEEP_TICKS = 30;

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Ability7.statusType();
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            long now = now(store);
            if ((now + chunk.getReferenceTo(index).getIndex()) % SWEEP_TICKS != 0) return;
            StatusSet set = chunk.getComponent(index, Ability7.statusType());
            if (set != null) set.sweep(now);
        }
    }

    // ======================== DAMAGE ========================
    /** A caster hit mid-cast: FailOnDamage ends the cast, Pushback delays it. After the engine's filters, so cancelled hits do nothing. */
    public static final class CastDamageSystem extends DamageEventSystem
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Query.and(Ability7.castStateType(), Ability7.abilitySetType());
        }

        @Override
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getInspectDamageGroup();
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled() || damage.getAmount() <= 0f) return;
            Casts.damaged(store, commandBuffer, chunk.getReferenceTo(index), damage.getAmount());
        }
    }

    // ======================== FLUSH ========================
    /** The sinks, applied with the store itself after everything that writes them. */
    public static final class FlushSystem extends TickingSystem<EntityStore>
    {
        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemDependency<>(Order.AFTER, AreaSystem.class));
        }

        @Override
        public void tick(float dt, int systemIndex, @Nonnull Store<EntityStore> store)
        {
            Flush.expire(store);
            Flush.flush(store);
        }
    }

    /** The flush's deferred projectile bodies, spawned once per world with the event's command buffer. */
    public static final class SpawnProjectilesSystem extends WorldEventSystem<EntityStore, Flush.SpawnProjectiles>
    {
        public SpawnProjectilesSystem() {
            super(Flush.SpawnProjectiles.class);
        }

        @Override
        public void handle(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Flush.SpawnProjectiles event) {
            Flush.spawnProjectiles(store, commandBuffer);
        }
    }
}
