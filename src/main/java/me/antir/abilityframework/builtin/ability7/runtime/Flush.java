package me.antir.abilityframework.builtin.ability7.runtime;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.OverlapBehavior;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.asset.type.model.config.ModelAsset;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.entity.knockback.KnockbackComponent;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.Invulnerable;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.modules.projectile.ProjectileModule;
import com.hypixel.hytale.server.core.modules.projectile.config.ProjectileConfig;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import it.unimi.dsi.fastutil.Pair;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledEntity;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.component.OwnedParts;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.component.StatusSet;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.core.progression.Progression;
import me.antir.abilityframework.builtin.ability7.core.status.Status;
import me.antir.abilityframework.builtin.ability7.core.status.StatusType;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Applies the sinks in a fixed order: velocity → damage → stats → effects → status → events → spawn
 * (D3). Runs from a ticking system with the store itself, after every system that writes sinks. Hooks
 * run here (events, OnSpawn) may write more, so it repeats a few passes until the sinks are empty.
 */
public final class Flush
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final int MAX_PASSES = 4;
    /** Ticks in a row the sinks may still hold work after {@link #MAX_PASSES} before it is dropped. */
    private static final int MAX_CARRIED_TICKS = 20;

    private Flush() {}

    public static void flush(Store<EntityStore> store)
    {
        A7World world = store.getResource(Ability7.worldType());
        for (int pass = 0; pass < MAX_PASSES && (!world.sinks.isEmpty() || world.evCount > 0); pass++)
        {
            // Writes made while this pass applies (a damage filter's hook, a stun's interrupted cast, an
            // event handler) land in the fresh buffer and go out next pass, instead of being cleared with this one.
            Sinks s = world.swapSinks();
            velocity(store, s);
            writes(store, s);
            damage(store, s);
            stats(store, s);
            effects(store, s);
            status(store, s);
            witnesses(store, s);
            events(store, world);
            spawns(store, world, s);
            seizes(store, world, s);
            invulnerable(store, world, s);
            s.clearRefs();
        }
        // What is left waits in the live buffer and goes out first next tick: a burst of reactions is
        // spread over ticks, not lost. Only a hook that keeps feeding itself tick after tick is dropped.
        if (world.sinks.isEmpty() && world.evCount == 0) world.carriedTicks = 0;
        else if (++world.carriedTicks > MAX_CARRIED_TICKS)
        {
            LOGGER.atWarning().log("[ability7] sinks still busy after %d ticks of %d passes; dropping (a hook feeding itself?)", MAX_CARRIED_TICKS, MAX_PASSES);
            // The dropped spawns and seizes give their cast joins back, after the clear, so an OnSettled
            // they bring about writes into the empty buffer instead of being dropped with the rest.
            List<CastToken> joined = new ArrayList<>();
            for (int i = 0; i < world.sinks.spawnCount; i++)
            {
                if (world.sinks.spawns[i].joined) joined.add(world.sinks.spawns[i].token);
            }
            for (Sinks.Seize z : world.sinks.seizes)
            {
                if (z.joined()) joined.add(z.token());
            }
            world.sinks.clearRefs();
            world.evCount = 0;
            world.carriedTicks = 0;
            for (CastToken t : joined) Casts.leaveQueued(store, t, true);
        }
        requestProjectiles(store, world);
    }

    private static void velocity(Store<EntityStore> store, Sinks s)
    {
        Vector3d v = new Vector3d();
        for (int i = 0; i < s.velCount; i++)
        {
            Ref<EntityStore> ref = s.velRef[i];
            if (ref == null || !ref.isValid()) continue;
            v.set(s.velX[i], s.velY[i], s.velZ[i]);
            ChangeVelocityType type = s.velSet[i] ? ChangeVelocityType.Set : ChangeVelocityType.Add;
            Velocity physics = store.getComponent(ref, Velocity.getComponentType());
            if (physics != null)
            {
                // A Set first zeroes core motion: a config'd push only replaces the client's overlay, so a fall would ride through it.
                if (s.velSet[i]) physics.addInstruction(new Vector3d(), null, ChangeVelocityType.Set);
                physics.addInstruction(new Vector3d(v), s.velConfig[i], type);
                continue;
            }
            KnockbackComponent kb = store.getComponent(ref, KnockbackComponent.getComponentType());
            if (kb == null)
            {
                kb = new KnockbackComponent();
                store.addComponent(ref, KnockbackComponent.getComponentType(), kb);
            }
            kb.setVelocity(new Vector3d(v));
            kb.setVelocityType(type);
        }
    }

    private static void writes(Store<EntityStore> store, Sinks s)
    {
        for (int i = 0; i < s.writes.size(); i++)
        {
            try
            {
                s.writes.get(i).apply(store);
            }
            catch (RuntimeException e)
            {
                LOGGER.atWarning().withCause(e).log("[ability7] a deferred write failed");
            }
        }
    }

    /**
     * The engine's Invulnerable marker, with our own expiry. An entity that already had it (and not
     * from us) is left alone: removing it later would break a designer-set flag.
     */
    private static void invulnerable(Store<EntityStore> store, A7World world, Sinks s)
    {
        for (int i = 0; i < s.invCount; i++)
        {
            Ref<EntityStore> ref = s.invRef[i];
            if (ref == null || !ref.isValid()) continue;
            boolean present = store.getComponent(ref, Invulnerable.getComponentType()) != null;
            if (present && !world.ownsInvulnerability(ref)) continue;
            if (!present) store.ensureComponent(ref, Invulnerable.getComponentType());
            world.invulnerableUntil(ref, s.invUntil[i]);
        }
    }

    /** Drops our invulnerability windows that ran out, and runs scheduled presentation (animation clears). */
    public static void expire(Store<EntityStore> store)
    {
        A7World world = store.getResource(Ability7.worldType());
        long now = store.getExternalData().getWorld().getTick();
        world.expireInvulnerability(now, ref -> store.tryRemoveComponent(ref, Invulnerable.getComponentType()));
        world.runDue(store, now);
        world.blocks.tick(store.getExternalData().getWorld(), now);
    }

    private static void damage(Store<EntityStore> store, Sinks s)
    {
        for (int i = 0; i < s.dmgCount; i++)
        {
            Ref<EntityStore> target = s.dmgTarget[i];
            if (target == null || !target.isValid()) continue;
            Ref<EntityStore> source = s.dmgSource[i];
            Damage.Source src = source != null && source.isValid() ? new A7DamageSource(source, s.dmgAbility[i]) : Damage.NULL_SOURCE;
            Damage d = new Damage(src, s.dmgCause[i], s.dmgAmount[i]);
            Ability7.extensions().decorateDamage(d, target, source, s.dmgAbility[i]);
            if (s.dmgDecorate[i] != null) s.dmgDecorate[i].accept(d);
            store.invoke(target, d);
        }
    }

    private static void stats(Store<EntityStore> store, Sinks s)
    {
        for (int i = 0; i < s.statCount; i++)
        {
            Ref<EntityStore> ref = s.statRef[i];
            if (ref == null || !ref.isValid() || s.statIndex[i] < 0) continue;
            EntityStatMap stats = store.getComponent(ref, EntityStatMap.getComponentType());
            if (stats == null) continue;
            if (s.statDelta[i] >= 0f) stats.addStatValue(s.statIndex[i], s.statDelta[i]);
            else stats.subtractStatValue(s.statIndex[i], -s.statDelta[i]);
        }
    }

    private static void effects(Store<EntityStore> store, Sinks s)
    {
        for (int i = 0; i < s.fxCount; i++)
        {
            Ref<EntityStore> ref = s.fxRef[i];
            if (ref == null || !ref.isValid() || s.fxIndex[i] < 0) continue;
            EffectControllerComponent controller = store.getComponent(ref, EffectControllerComponent.getComponentType());
            EntityEffect effect = EntityEffect.getAssetMap().getAsset(s.fxIndex[i]);
            if (controller == null || effect == null) continue;
            if (s.fxSeconds[i] == Sinks.REMOVE_EFFECT) controller.removeEffect(ref, s.fxIndex[i], store);
            else if (s.fxSeconds[i] > 0f) controller.addEffect(ref, s.fxIndex[i], effect, s.fxSeconds[i], OverlapBehavior.OVERWRITE, store);
            else controller.addEffect(ref, s.fxIndex[i], effect, store);
        }
    }

    private static void status(Store<EntityStore> store, Sinks s)
    {
        long now = s.stCount > 0 ? store.getExternalData().getWorld().getTick() : 0L;
        for (int i = 0; i < s.stCount; i++)
        {
            Ref<EntityStore> ref = s.stRef[i];
            if (ref == null || !ref.isValid()) continue;
            StatusSet set = store.getComponent(ref, Ability7.statusType());
            if (set == null)
            {
                if (s.stStacks[i] <= 0) continue;
                set = new StatusSet();
                store.addComponent(ref, Ability7.statusType(), set);
            }
            set.apply(s.stId[i], s.stStacks[i], s.stExpire[i], s.stDecay[i], now);
        }
        // Typed statuses go straight to the store: a hit later this tick already finds them in the archetype.
        for (int i = 0; i < s.tsCount; i++)
        {
            Ref<EntityStore> ref = s.tsRef[i];
            if (ref == null || !ref.isValid()) continue;
            if (s.tsValue[i] == null) store.removeComponentIfExists(ref, s.tsType[i].componentType());
            else put(store, ref, s.tsType[i], s.tsValue[i]);
        }
    }

    /** Effects and statuses that landed on someone else: they have now been on the receiving end of that ability. */
    private static void witnesses(Store<EntityStore> store, Sinks s)
    {
        for (int i = 0; i < s.witCount; i++)
        {
            Ref<EntityStore> ref = s.witRef[i];
            if (ref == null || !ref.isValid()) continue;
            Progression.witnessedBy(store, store, ref, s.witSource[i], s.witAbility[i]);
        }
    }

    private static <S extends Status> void put(Store<EntityStore> store, Ref<EntityStore> ref, StatusType<S> type, Status value)
    {
        Status merged = value.replacing(store.getComponent(ref, type.componentType()));
        @SuppressWarnings("unchecked")
        S s = (S) merged;
        store.putComponent(ref, type.componentType(), s);
    }

    private static void events(Store<EntityStore> store, A7World world)
    {
        int n = world.evCount;
        world.evCount = 0;
        for (int i = 0; i < n; i++)
        {
            Ref<EntityStore> target = world.evTarget[i];
            world.evTarget[i] = null;
            world.evSender[i] = null;
            if (target == null || !target.isValid())
            {
                Casts.trace("event %s: target gone", Symbols.name(world.evId[i]));
                continue;
            }
            Owned owned = store.getComponent(target, Ability7.ownedType());
            if (owned == null || owned.def == null || !owned.live())
            {
                Casts.trace("event %s: target is not a live owned entity", Symbols.name(world.evId[i]));
                continue;
            }
            Hook h = owned.def.on(owned.state, world.evId[i]);
            if (Casts.tracing()) Casts.trace("event %s -> %s in state %s%s", Symbols.name(world.evId[i]), owned.def.id, owned.def.states[Math.min(owned.state, owned.def.states.length - 1)], h == null ? ": no handler" : "");
            if (h == null) continue;
            EffectContext ctx = world.acquire().entityFrame(store, store, target, owned);
            try
            {
                h.run(ctx);
            }
            finally
            {
                world.release(ctx);
            }
        }
    }

    // ======================== SPAWNS ========================
    private static void spawns(Store<EntityStore> store, A7World world, Sinks s)
    {
        int n = s.spawnCount;
        for (int i = 0; i < n; i++)
        {
            Sinks.SpawnRequest req = s.spawns[i];
            try
            {
                spawn(store, world, req);
            }
            catch (RuntimeException e)
            {
                LOGGER.atWarning().withCause(e).log("[ability7] spawn of entity #%d failed", req.entityIndex);
            }
            // Still held = no entity took it (see spawn); one that did leaves it when it ends, even if OnSpawn threw.
            Casts.leaveQueued(store, req.token, req.joined);
            req.joined = false;
        }
    }

    /** The {@code Seized} event a taken entity receives, so its {@code On.Seized} can turn on its old owner. */
    static final int SEIZED = Symbols.intern("Seized");

    /**
     * Re-parents seized entities: off the old owner's roster and cast, onto the new owner's, then any
     * swap of definition or state, then the {@code Seized} event (from the new owner) for what it does next.
     */
    private static void seizes(Store<EntityStore> store, A7World world, Sinks s)
    {
        for (Sinks.Seize z : s.seizes)
        {
            Ref<EntityStore> ref = z.entity(), owner = z.owner();
            Owned o = ref != null && ref.isValid() ? store.getComponent(ref, Ability7.ownedType()) : null;
            if (o == null || !o.live() || owner == null || !owner.isValid())
            {
                Casts.leaveQueued(store, z.token(), z.joined());
                continue;
            }

            Ref<EntityStore> was = o.ownerRef;
            if (was != null && was.isValid())
            {
                OwnedRoster old = store.getComponent(was, Ability7.rosterType());
                if (old != null) old.remove(ref);
                // Nor can the old owner still reach it through a named ref (a Tell, a Recall by slot).
                AbilitySet oldSet = store.getComponent(was, Ability7.abilitySetType());
                for (int i = 0; oldSet != null && i < oldSet.count(); i++)
                {
                    Ref<EntityStore>[] refs = oldSet.get(i).refs;
                    for (int r = 0; r < refs.length; r++)
                    {
                        if (OwnedRoster.same(refs[r], ref)) refs[r] = null;
                    }
                }
                rosterChanged(store, was);
            }
            Casts.leave(store, store, o);
            o.ownerRef = owner;
            UUIDComponent uuid = store.getComponent(owner, UUIDComponent.getComponentType());
            o.ownerUuid = uuid != null ? uuid.getUuid() : null;
            o.token = z.token();
            o.castId = z.castId();
            o.abilityIndex = z.abilityIndex();
            o.level = z.level();
            if (z.group() != 0) o.group = z.group();
            // The join the op took when it queued (a cast that had settled by then took none).
            o.joined = z.joined();

            OwnedRoster roster = store.getComponent(owner, Ability7.rosterType());
            if (roster == null)
            {
                roster = new OwnedRoster();
                store.addComponent(owner, Ability7.rosterType(), roster);
            }
            roster.add(ref, o.group);
            rosterChanged(store, owner);

            EffectContext ctx = world.acquire().entityFrame(store, store, ref, o);
            try
            {
                if (z.become() >= 0) OwnedApi.become(ctx, ref, o, z.become());
                int state = z.state() != null && o.def != null ? o.def.stateIndex(z.state()) : -1;
                if (state >= 0) OwnedApi.setState(ctx, ref, o, state);
            }
            finally
            {
                world.release(ctx);
            }
            world.send(ref, owner, SEIZED);
        }
    }

    /** Hands the request's cast join to the entity (clearing {@code req.joined}) once one exists or a projectile waits to. */
    private static void spawn(Store<EntityStore> store, A7World world, Sinks.SpawnRequest req)
    {
        CompiledEntity def = Ability7.definitions().entity(req.entityIndex);
        Ref<EntityStore> owner = req.owner;
        if (def == null || owner == null || !owner.isValid()) return;
        long now = store.getExternalData().getWorld().getTick();

        // ---- roster cap ----
        OwnedRoster roster = store.getComponent(owner, Ability7.rosterType());
        if (roster == null)
        {
            roster = new OwnedRoster();
            store.addComponent(owner, Ability7.rosterType(), roster);
        }
        roster.prune();
        int group = req.group != 0 ? req.group : Symbols.intern(def.id);
        int live = roster.liveCount(group, store);
        if (req.cap > 0 && live >= req.cap)
        {
            if (req.failAtCap) return;
            // Replace as many of the oldest as it takes to make room (a lowered cap trims at once).
            for (int over = live - req.cap; over >= 0; over--) OwnedApi.end(store, roster.oldestLive(group, store), EndReason.Replaced);
        }

        Owned owned = new Owned();
        owned.ownerRef = owner;
        UUIDComponent uuid = store.getComponent(owner, UUIDComponent.getComponentType());
        owned.ownerUuid = uuid != null ? uuid.getUuid() : null;
        owned.ownerIsPlayer = store.getComponent(owner, com.hypixel.hytale.server.core.universe.PlayerRef.getComponentType()) != null;
        owned.entityIndex = def.index;
        owned.def = def;
        owned.abilityIndex = req.abilityIndex;
        owned.moveIndex = req.moveIndex;
        owned.level = req.level;
        owned.castId = req.castId;
        owned.token = req.token;
        owned.joined = req.joined;
        owned.charge = req.charge;
        owned.chargeTime = req.chargeTime;
        owned.chargeRatio = req.chargeRatio;
        owned.labelMask = def.labelMask;
        owned.group = group;
        int born = req.state != null ? def.stateIndex(req.state) : -1;
        owned.state = born >= 0 ? born : def.defaultState;
        owned.birthTick = now;
        owned.params = req.params != null ? req.params : new float[def.paramNames.length];
        owned.vars = def.varInitial.clone();
        Vector3d dir = new Vector3d();
        com.hypixel.hytale.math.vector.Vector3dUtil.setYawPitch(req.yaw, req.pitch, dir);
        owned.dirX = (float) dir.x;
        owned.dirY = (float) dir.y;
        owned.dirZ = (float) dir.z;

        Vector3d pos = new Vector3d(req.x, req.y, req.z);
        Rotation3f rot = new Rotation3f(req.pitch, req.yaw, 0f);
        Ref<EntityStore> ref;
        switch (def.body)
        {
            case NPC -> ref = spawnNpc(store, def, owned, pos, rot);
            case PROJECTILE ->
            {
                world.pendingProjectiles.add(new A7World.PendingProjectile(req.entityIndex, owned, pos, dir));
                req.joined = false;
                return;
            }
            default -> ref = spawnPlain(store, def, owned, pos, rot, req);
        }
        if (ref == null) return;
        // The entity exists and holds the join now; from here its own end gives it back.
        req.joined = false;
        adopt(store, world, ref, owned, roster, req.refSlot, req.instanceSlot, now);
    }

    /** Roster, ref slot, lifetime and OnSpawn — shared by every body source. */
    static void adopt(Store<EntityStore> store, A7World world, Ref<EntityStore> ref, Owned owned, OwnedRoster roster,
                      int refSlot, int instanceSlot, long now)
    {
        CompiledEntity def = owned.def;

        roster.add(ref, owned.group);
        if (def.hasArea()) world.areaHolders.add(ref);
        rosterChanged(store, owned.ownerRef);
        if (refSlot >= 0 && instanceSlot >= 0)
        {
            AbilitySet set = store.getComponent(owned.ownerRef, Ability7.abilitySetType());
            if (set != null && instanceSlot < set.count() && refSlot < set.get(instanceSlot).refs.length) set.get(instanceSlot).refs[refSlot] = ref;
        }
        EffectContext ctx = world.acquire().entityFrame(store, store, ref, owned);
        try
        {
            if (def.lifetime != null)
            {
                float life = def.lifetime.eval(ctx);
                owned.endTick = life > 0f ? now + Math.max(1L, ctx.ticks(life)) : Long.MAX_VALUE;
            }
            def.onSpawn.run(ctx);
            // The state it is born in is entered too, as a later SetState enters one: its OnEnter runs once.
            int born = Math.min(owned.state, def.states.length - 1);
            if (born >= 0 && !owned.ended && !def.onEnterState[born].isEmpty()) def.onEnterState[born].run(ctx);
        }
        finally
        {
            world.release(ctx);
        }
    }

    private static Ref<EntityStore> spawnPlain(Store<EntityStore> store, CompiledEntity def, Owned owned, Vector3d pos, Rotation3f rot,
                                               Sinks.SpawnRequest req)
    {
        Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
        // Read per spawn, so a roll the thrower handed in (With) lies the drawn body the way the carve is cut.
        if (def.roll != Expr.ZERO)
        {
            float roll = bodyValue(store, def.roll, owned);
            if (roll != 0f) rot = new Rotation3f(rot.pitch(), rot.yaw(), (float) Math.toRadians(roll));
        }
        holder.addComponent(TransformComponent.getComponentType(), new TransformComponent(pos, rot));
        holder.addComponent(HeadRotation.getComponentType(), new HeadRotation(rot));
        holder.addComponent(UUIDComponent.getComponentType(), new UUIDComponent(UUID.randomUUID()));
        // A Persist entity is saved with its chunk (Owned, Pool and Structure have codecs); every other one never is.
        if (!def.persist) holder.ensureComponent(EntityStore.REGISTRY.getNonSerializedComponentType());
        // A body picked by weight, each with its own scale on the entity's.
        String bodyAsset = def.model;
        float variantScale = 1f;
        if (def.modelVariants != null && def.modelVariants.length > 0)
        {
            float total = 0f;
            for (float w : def.variantWeight) total += w;
            float roll = (float) (java.util.concurrent.ThreadLocalRandom.current().nextDouble() * total);
            int pick = def.modelVariants.length - 1;
            for (int i = 0; i < def.variantWeight.length; i++)
            {
                roll -= def.variantWeight[i];
                if (roll < 0f)
                {
                    pick = i;
                    break;
                }
            }
            bodyAsset = def.modelVariants[pick];
            variantScale = def.variantScale[pick];
        }
        if (def.body == CompiledEntity.BodyKind.MODEL && bodyAsset != null)
        {
            ModelAsset asset = ModelAsset.getAssetMap().getAsset(bodyAsset);
            if (asset == null) LOGGER.atWarning().log("[ability7] entity %s: unknown model '%s'", def.id, bodyAsset);
            else
            {
                float scale = Math.max(0.01f, bodyValue(store, def.scale, owned) * variantScale);
                Model built = Model.createScaledModel(asset, scale);
                holder.addComponent(NetworkId.getComponentType(), new NetworkId(store.getExternalData().takeNextNetworkId()));
                holder.addComponent(ModelComponent.getComponentType(), new ModelComponent(built));
                if (def.hitbox > 0f) holder.addComponent(BoundingBox.getComponentType(), hitbox(def.hitbox));
                else if (built.getBoundingBox() != null) holder.addComponent(BoundingBox.getComponentType(), new BoundingBox(built.getBoundingBox()));
            }
        }
        // No model but a Hitbox: an invisible body (never sent to clients) that sweeps and rays still find.
        else if (def.hitbox > 0f) holder.addComponent(BoundingBox.getComponentType(), hitbox(def.hitbox));
        attachParts(store, holder, def, owned);
        return store.addEntity(holder, AddReason.SPAWN);
    }

    /**
     * After a {@code Become}: the body follows the definition the entity now runs. The model is rebuilt at
     * the new scale (with its bounding box, so a grown orb is grabbed and swept at its new size), and the
     * parts the new definition needs and the old one lacked are attached; timers are resized.
     */
    static void rebody(Store<EntityStore> store, Ref<EntityStore> ref, Owned owned)
    {
        CompiledEntity def = owned.def;
        if (ref == null || !ref.isValid() || def == null) return;
        if (def.body == CompiledEntity.BodyKind.MODEL && def.model != null)
        {
            ModelAsset asset = ModelAsset.getAssetMap().getAsset(def.model);
            if (asset != null)
            {
                Model built = Model.createScaledModel(asset, scaleOf(store, def, owned));
                if (store.getComponent(ref, NetworkId.getComponentType()) == null)
                    store.addComponent(ref, NetworkId.getComponentType(), new NetworkId(store.getExternalData().takeNextNetworkId()));
                store.putComponent(ref, ModelComponent.getComponentType(), new ModelComponent(built));
                if (built.getBoundingBox() != null) store.putComponent(ref, BoundingBox.getComponentType(), new BoundingBox(built.getBoundingBox()));
            }
        }
        if (def.hasTimers())
        {
            OwnedParts.Timers timers = store.getComponent(ref, Ability7.timersType());
            if (timers == null)
            {
                timers = new OwnedParts.Timers();
                timers.next = new long[def.maxTimers];
                store.addComponent(ref, Ability7.timersType(), timers);
            }
            else if (timers.next.length < def.maxTimers) timers.next = new long[def.maxTimers];
        }
        if (def.hasMotion() && store.getComponent(ref, Ability7.motionType()) == null) store.addComponent(ref, Ability7.motionType(), new OwnedParts.Motion());
        if (def.hasArea() && store.getComponent(ref, Ability7.areaType()) == null) store.addComponent(ref, Ability7.areaType(), new OwnedParts.Area());
    }

    private static float scaleOf(Store<EntityStore> store, CompiledEntity def, Owned owned) {
        return Math.max(0.01f, bodyValue(store, def.scale, owned));
    }

    /** One of the body's formulas (scale, roll), read against the entity's own params, vars, charge and level. */
    private static float bodyValue(Store<EntityStore> store, Expr expr, Owned owned)
    {
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().bareFrame(store, store, owned.ownerRef);
        try
        {
            ctx.params = owned.params;
            ctx.vars = owned.vars;
            ctx.charge = owned.charge;
            ctx.level = owned.level;
            return expr.eval(ctx);
        }
        finally
        {
            world.release(ctx);
        }
    }

    /** A cube {@code half} wide each way, standing on the feet. */
    private static BoundingBox hitbox(float half) {
        return new BoundingBox(new com.hypixel.hytale.math.shape.Box(-half, 0, -half, half, half * 2, half));
    }

    private static Ref<EntityStore> spawnNpc(Store<EntityStore> store, CompiledEntity def, Owned owned, Vector3d pos, Rotation3f rot)
    {
        int role = NPCPlugin.get().getIndex(def.npcRole);
        if (role < 0)
        {
            LOGGER.atWarning().log("[ability7] entity %s: unknown NPC role '%s'", def.id, def.npcRole);
            return null;
        }
        Pair<Ref<EntityStore>, NPCComponent> result = NPCPlugin.get().spawnEntity(store, role, pos, rot, null,
            (npc, holder, s) -> attachParts(store, holder, def, owned),
            (npc, ref, s) -> {});
        return result != null ? result.first() : null;
    }

    static void attachParts(Store<EntityStore> store, Holder<EntityStore> holder, CompiledEntity def, Owned owned)
    {
        holder.addComponent(Ability7.ownedType(), owned);
        if (def.hasTimers())
        {
            OwnedParts.Timers timers = new OwnedParts.Timers();
            timers.next = new long[def.maxTimers];
            holder.addComponent(Ability7.timersType(), timers);
        }
        if (def.hasMotion()) holder.addComponent(Ability7.motionType(), new OwnedParts.Motion());
        if (def.hasArea()) holder.addComponent(Ability7.areaType(), new OwnedParts.Area());
        if (def.structure == null && !def.hasPool() && def.extensionParts.length == 0) return;

        // Resolved now, against the entity's own params and its owner: a structure keeps building and a pool
        // keeps draining with nobody left to ask.
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().bareFrame(store, store, owned.ownerRef);
        try
        {
            ctx.owned = owned;
            ctx.entity = def;
            ctx.params = owned.params;
            ctx.vars = owned.vars;
            ctx.level = owned.level;
            ctx.charge = owned.charge;
            ctx.chargeTime = owned.chargeTime;
            ctx.chargeRatio = owned.chargeRatio;
            ctx.abilityIndex = owned.abilityIndex;
            ctx.castId = owned.castId;
            ctx.token = owned.token;
            AbilitySet set = owned.ownerRef != null && owned.ownerRef.isValid() ? store.getComponent(owned.ownerRef, Ability7.abilitySetType()) : null;
            ctx.set = set;
            ctx.slot = set != null ? set.slotOf(owned.abilityIndex) : -1;
            ctx.instance = ctx.slot >= 0 ? set.get(ctx.slot) : null;
            ctx.ability = ctx.instance != null ? ctx.instance.resolved : null;
            if (def.structure != null)
                holder.addComponent(me.antir.abilityframework.builtin.ability.components.constructEntities.Structure.getComponentType(),
                    def.structure.resolve(ctx, new Vector3d(owned.dirX, owned.dirY, owned.dirZ)));
            if (def.hasPool())
            {
                OwnedParts.Pool pool = new OwnedParts.Pool();
                pool.max = Math.max(0f, def.poolMax.eval(ctx));
                pool.value = pool.max;
                pool.rate = def.poolRate.eval(ctx);
                pool.paused = def.poolPaused;
                pool.anchor = ctx.now;
                holder.addComponent(Ability7.poolType(), pool);
            }
            for (var part : def.extensionParts) part.attach(holder, ctx);
        }
        finally
        {
            world.release(ctx);
        }
    }

    /** A GroupCount in a When may have flipped: the owner's keys are rebound. */
    public static void rosterChanged(com.hypixel.hytale.component.ComponentAccessor<EntityStore> access, Ref<EntityStore> owner)
    {
        if (owner == null || !owner.isValid()) return;
        AbilitySet set = access.getComponent(owner, Ability7.abilitySetType());
        if (set != null) set.markDirty(AbilitySet.DIRTY_BIND);
    }

    /**
     * Asks for the projectiles waiting in {@link A7World#pendingProjectiles}: the engine spawns them only
     * through a command buffer, which a world event's handler has ({@code SpawnProjectilesSystem}).
     */
    public static final class SpawnProjectiles extends com.hypixel.hytale.component.system.EcsEvent
    {
        static final SpawnProjectiles INSTANCE = new SpawnProjectiles();
    }

    /** After the flush: the projectiles its spawns deferred, while this tick's command buffer is open. */
    static void requestProjectiles(Store<EntityStore> store, A7World world)
    {
        if (!world.pendingProjectiles.isEmpty()) store.invoke(SpawnProjectiles.INSTANCE);
    }

    /** Spawns every waiting projectile; one whose owner is gone is dropped (it has no one to fire it). */
    public static void spawnProjectiles(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer)
    {
        A7World world = store.getResource(Ability7.worldType());
        List<A7World.PendingProjectile> pending = world.pendingProjectiles;
        if (pending.isEmpty()) return;
        List<A7World.PendingProjectile> due = new ArrayList<>(pending);
        pending.clear();
        for (A7World.PendingProjectile p : due)
        {
            Ref<EntityStore> owner = p.owned().ownerRef;
            CompiledEntity def = p.owned().def;
            ProjectileConfig config = owner != null && owner.isValid() ? ProjectileConfig.getAssetMap().getAsset(def.projectile) : null;
            if (config == null && owner != null && owner.isValid())
                LOGGER.atWarning().log("[ability7] entity %s: unknown projectile config '%s'", def.id, def.projectile);
            Ref<EntityStore> ref = config != null ? ProjectileModule.get().spawnProjectile(owner, commandBuffer, config, p.pos(), p.dir()) : null;
            if (ref == null)
            {
                // It never existed: give back the cast join the spawn took.
                Casts.leave(store, commandBuffer, p.owned());
                continue;
            }
            // Our parts ride the engine's projectile (P5): attached once the projectile exists.
            commandBuffer.addComponent(ref, Ability7.ownedType(), p.owned());
            if (def.hasTimers())
            {
                OwnedParts.Timers timers = new OwnedParts.Timers();
                timers.next = new long[def.maxTimers];
                commandBuffer.addComponent(ref, Ability7.timersType(), timers);
            }
            if (def.hasArea()) commandBuffer.addComponent(ref, Ability7.areaType(), new OwnedParts.Area());
            OwnedRoster roster = commandBuffer.getComponent(owner, Ability7.rosterType());
            if (roster != null) roster.add(ref, p.owned().group);
            rosterChanged(commandBuffer, owner);
            p.owned().pendingSpawnHooks = true;
        }
    }
}
