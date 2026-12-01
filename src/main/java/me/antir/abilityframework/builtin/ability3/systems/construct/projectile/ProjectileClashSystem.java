package me.antir.abilityframework.builtin.ability3.systems.construct.projectile;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.core.runner.SuspensionOps;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ClashBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructActions;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.component.resource.ClashLedger;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.query.EntityScan;
import me.antir.abilityframework.builtin.ability3.core.vfx.Vfx;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.data.XorShiftRandom;
import me.antir.abilityframework.builtin.ability3.data.damage.AbilityDamage;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;
import me.antir.abilityframework.builtin.ability3.api.events.AbilitySignalEvent;
import me.antir.abilityframework.builtin.ability3.systems.construct.behavior.BehaviorStages;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Drives the projectile beam clash (see {@link ClashBehavior}). Runs in the PostMotion stage, after
 * {@code AbilityProjectileSystem} has integrated this tick's flight, in two modes per projectile:
 *
 * <ul>
 * <li><b>Scanning</b> (no partner): pairs off against the {@link ClashLedger} roster — clash
 * projectiles that ticked earlier this same tick — then appends itself. Constructs are usually
 * absent from the tangible KD-tree, so the roster stands in for a spatial scan. On a match the pair
 * locks: powers snapshot, both suspend MOTION|ACTIONS|TIMELINE|BEHAVIORS (flight, OnTick pulls,
 * lifetime and homing all freeze; INTERACTIONS stays live so SignalListeners still hear the clash
 * signals), unless one side already dominates — then the weaker despawns without the winner ever
 * pausing.</li>
 * <li><b>Clashing</b> (partner set): the pair's driver (lower entity index) re-reads both powers
 * each tick — a live {@code PowerKey} number keeps the contest dynamic — pushes the locked pair
 * along the stronger side's flight axis (speed ramping from 0 at {@code 1+PushThreshold} up to
 * {@code MaxPushSpeed} at {@code DominateRatio}), jitters both models around their anchors, re-emits
 * the clash particle at the midpoint, and runs the stalemate countdown. Countdown expiry resolves as
 * a win when someone was pushing, else detonates both in a sphere of AoE damage.</li>
 * </ul>
 *
 * <p>Known prototype limits: a locked pair being pushed ignores terrain (no block sweep while
 * MOTION is suspended), entities walking into the locked beams take no contact damage (resolution
 * damage only), and detection is proximity-at-tick-end, so very fast projectiles can tunnel past
 * each other — size {@code DetectRadius} against closing speed.
 */
public class ProjectileClashSystem extends EntityTickingSystem<EntityStore>
{
    private static final HytaleLogger logger = HytaleLogger.forEnclosingClass();

    /** Everything the clash freezes; INTERACTIONS deliberately excluded so clash signals still land. */
    private static final int CLASH_MASK = Suspension.MOTION | Suspension.ACTIONS | Suspension.TIMELINE | Suspension.BEHAVIORS;

    public static final String SIGNAL_START = "ClashStart";
    public static final String SIGNAL_WIN = "ClashWin";
    public static final String SIGNAL_LOSE = "ClashLose";
    public static final String SIGNAL_STALEMATE = "ClashStalemate";

    private static final ComponentType<EntityStore, ClashBehavior> CLASH_TYPE = ClashBehavior.componentType();
    private static final double PARTICLE_RANGE = 64.0;

    // AbilityData keys the transitions publish before the behavior's OnStart/OnWin/OnLose/OnStalemate
    // lists (and any SignalListener) run — actions read them with FetchValue/@Param.
    private static final int KEY_POWER = DataKeys.intern("ClashPower");
    private static final int KEY_OPPONENT_POWER = DataKeys.intern("ClashOpponentPower");
    private static final int KEY_RATIO = DataKeys.intern("ClashRatio");
    private static final int KEY_DAMAGE = DataKeys.intern("ClashDamage");
    private static final int KEY_RADIUS = DataKeys.intern("ClashRadius");

    /** Per-thread scratch (worlds tick on their own threads; see AbilityProjectileSystem). */
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private static final class Scratch
    {
        final XorShiftRandom rng = new XorShiftRandom();
        final Vector3d point = new Vector3d();
        final Vector3d mid = new Vector3d();
        final ArrayList<Ref<EntityStore>> candidates = new ArrayList<>();
    }

    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(Construct.getComponentType(), ProjectileBehavior.componentType(), CLASH_TYPE);
    }

    /** After Motion: pairs are detected (and anchors re-frozen) against this tick's final positions. */
    @Override
    public SystemGroup<EntityStore> getGroup() {
        return BehaviorStages.groupFor(ConstructBehavior.Stage.PostMotion);
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        ClashBehavior clash = archetypeChunk.getComponent(entityIdx, CLASH_TYPE);
        Ref<EntityStore> self = archetypeChunk.getReferenceTo(entityIdx);
        if (clash == null || !self.isValid()) return;

        World world = store.getExternalData().getWorld();
        if (clash.partner == null)
        {
            scan(store, commandBuffer, self, clash, world);
            return;
        }

        // Locked. Partner gone (killed externally, unloaded) or no longer locked to us → resume flight.
        ClashBehavior other = clash.partner.isValid() ? commandBuffer.getComponent(clash.partner, CLASH_TYPE) : null;
        if (other == null || other.partner == null || !AbilityContext.sameEntity(other.partner, self))
        {
            logger.at(java.util.logging.Level.INFO).log("[clash] partner lost — survivor resumes flight");
            release(commandBuffer, self, clash, world);
            return;
        }

        // One driver per pair runs the whole pair tick (the canonical-processor trick).
        if (self.getIndex() < clash.partner.getIndex())
            pairTick(deltaTime, store, commandBuffer, self, clash, clash.partner, other, world);
    }

    // ---- detection -------------------------------------------------------

    private void scan(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                      ClashBehavior clash, World world)
    {
        ProjectileBehavior projectile = commandBuffer.getComponent(self, ProjectileBehavior.componentType());
        if (projectile == null || projectile.launchPlan != null) return;
        // Held by something else (Stop reaction, attachment) — a frozen projectile doesn't initiate.
        if (Suspension.isSuspended(commandBuffer, self, Suspension.MOTION)) return;
        TransformComponent transform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
        if (transform == null) return;
        Construct tag = commandBuffer.getComponent(self, Construct.getComponentType());
        if (tag == null) return;

        Vector3d pos = transform.getPosition();
        ClashLedger ledger = commandBuffer.getResource(ClashLedger.getResourceType());
        ledger.beginTick(world.getTick());

        for (int i = 0; i < ledger.size(); i++)
        {
            ClashLedger.Entry entry = ledger.get(i);
            Ref<EntityStore> candidate = entry.ref;
            if (candidate == null || !candidate.isValid() || AbilityContext.sameEntity(candidate, self)) continue;
            double reach = clash.detectRadius + entry.radius;
            double dx = pos.x - entry.x;
            double dy = pos.y - entry.y;
            double dz = pos.z - entry.z;
            if (dx * dx + dy * dy + dz * dz > reach * reach) continue;

            ClashBehavior otherClash = commandBuffer.getComponent(candidate, CLASH_TYPE);
            if (otherClash == null || otherClash.partner != null) continue;
            Construct otherTag = commandBuffer.getComponent(candidate, Construct.getComponentType());
            if (otherTag == null) continue;
            if (otherTag.isOwnedBy(tag.ownerUuid))
            {
                // Same caster: only the testing opt-in clashes them, and never a same-cast volley.
                if (!clash.allowSameOwner || !otherClash.allowSameOwner || otherTag.castId == tag.castId) continue;
            }

            beginClash(store, commandBuffer, self, clash, candidate, otherClash, world);
            return;
        }

        ledger.add(self, pos, clash.detectRadius);
    }

    private void beginClash(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                            Ref<EntityStore> a, ClashBehavior clashA, Ref<EntityStore> b, ClashBehavior clashB, World world)
    {
        arm(commandBuffer, a, clashA, b);
        arm(commandBuffer, b, clashB, a);

        double powerA = resolvePower(commandBuffer, a, clashA);
        double powerB = resolvePower(commandBuffer, b, clashB);
        clashA.clashPower = powerA;
        clashB.clashPower = powerB;

        // Overwhelming advantage on contact: the weaker shot dies instantly, the winner never pauses.
        boolean aStronger = powerA >= powerB;
        ClashBehavior strong = aStronger ? clashA : clashB;
        double ratio = ratio(Math.max(powerA, powerB), Math.min(powerA, powerB));
        if (ratio >= strong.dominateRatio.get(strong.clashLevel))
        {
            Ref<EntityStore> winner = aStronger ? a : b;
            Ref<EntityStore> loser = aStronger ? b : a;
            ClashBehavior winnerClash = aStronger ? clashA : clashB;
            ClashBehavior loserClash = aStronger ? clashB : clashA;
            trace(store, commandBuffer, a, b, String.format("clash dominate on contact: %.0f vs %.0f (x%.2f) — weaker despawned",
                Math.max(powerA, powerB), Math.min(powerA, powerB), ratio));
            publish(commandBuffer, winner, winnerClash, loserClash.clashPower, ratio, -1.0, 0.0, world.getTick());
            runList(store, commandBuffer, winner, winnerClash, winnerClash.onWin, loser);
            signal(commandBuffer, winner, winnerClash, loser, SIGNAL_WIN, ratio);
            detonateLoser(store, commandBuffer, loser, loserClash, winner, winnerClash, ratio, world);
            clear(winnerClash); // the winner never paused — just unlink it
            return;
        }

        // The pair's shared countdown, on both sides so either surviving one carries it.
        int ticks = Math.max(1, Math.round(strong.stalemateSeconds.get(strong.clashLevel) * world.getTps()));
        clashA.ticksRemaining = ticks;
        clashB.ticksRemaining = ticks;

        SuspensionOps.suspend(commandBuffer, a, CLASH_MASK, world.getTick(), world.getTps());
        SuspensionOps.suspend(commandBuffer, b, CLASH_MASK, world.getTick(), world.getTps());
        trace(store, commandBuffer, a, b, String.format("clash lock: %.0f vs %.0f (x%.2f), stalemate in %d ticks",
            powerA, powerB, ratio, ticks));
        publish(commandBuffer, a, clashA, powerB, ratio, -1.0, 0.0, world.getTick());
        publish(commandBuffer, b, clashB, powerA, ratio, -1.0, 0.0, world.getTick());
        runList(store, commandBuffer, a, clashA, clashA.onStart, b);
        runList(store, commandBuffer, b, clashB, clashB.onStart, a);
        signal(commandBuffer, a, clashA, b, SIGNAL_START, ratio);
        signal(commandBuffer, b, clashB, a, SIGNAL_START, ratio);
    }

    /** Locks one side: partner ref, frozen anchor, push axis from its live velocity, level snapshot. */
    private static void arm(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self, ClashBehavior clash,
                            Ref<EntityStore> partner)
    {
        clash.partner = partner;
        clash.particleCooldown = 0;
        ProjectileBehavior projectile = commandBuffer.getComponent(self, ProjectileBehavior.componentType());
        TransformComponent transform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
        TransformComponent partnerTransform = commandBuffer.getComponent(partner, TransformComponent.getComponentType());
        if (transform != null) clash.anchor.set(transform.getPosition());
        clash.clashLevel = projectile != null ? projectile.level : 1;
        if (projectile != null && projectile.velocity.lengthSquared() > 1.0e-9)
        {
            clash.pushDir.set(projectile.velocity).normalize();
        }
        else if (transform != null && partnerTransform != null)
        {
            clash.pushDir.set(partnerTransform.getPosition()).sub(transform.getPosition());
            if (clash.pushDir.lengthSquared() > 1.0e-9) clash.pushDir.normalize();
            else clash.pushDir.set(0.0, 0.0, 1.0);
        }
        else
        {
            clash.pushDir.set(0.0, 0.0, 1.0);
        }
    }

    // ---- the locked pair, once per tick (driver side) ----------------------

    private void pairTick(float dt, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                          Ref<EntityStore> a, ClashBehavior clashA, Ref<EntityStore> b, ClashBehavior clashB, World world)
    {
        // Live re-read: a PowerKey number an ability keeps writing (output stance, charge bleed)
        // shifts the contest mid-clash.
        clashA.clashPower = resolvePower(commandBuffer, a, clashA);
        clashB.clashPower = resolvePower(commandBuffer, b, clashB);
        boolean aStronger = clashA.clashPower >= clashB.clashPower;
        Ref<EntityStore> strongRef = aStronger ? a : b;
        Ref<EntityStore> weakRef = aStronger ? b : a;
        ClashBehavior strong = aStronger ? clashA : clashB;
        ClashBehavior weak = aStronger ? clashB : clashA;
        double ratio = ratio(strong.clashPower, weak.clashPower);

        if (ratio >= strong.dominateRatio.get(strong.clashLevel))
        {
            resolveWin(store, commandBuffer, strongRef, strong, weakRef, weak, ratio, world);
            return;
        }

        // Push: the stronger side grinds the pair along its own flight axis, no rotation, speed
        // ramping with the advantage.
        float threshold = 1.0f + strong.pushThreshold;
        boolean pushing = ratio >= threshold;
        if (pushing)
        {
            float dominate = strong.dominateRatio.get(strong.clashLevel);
            float span = dominate - threshold;
            double fraction = span > 1.0e-6f ? Math.min(1.0, (ratio - threshold) / span) : 1.0;
            double step = strong.maxPushSpeed.get(strong.clashLevel) * fraction * dt;
            clashA.anchor.fma(step, strong.pushDir);
            clashB.anchor.fma(step, strong.pushDir);
        }

        if (--clashA.ticksRemaining <= 0)
        {
            if (pushing) resolveWin(store, commandBuffer, strongRef, strong, weakRef, weak, ratio, world);
            else resolveExplosion(store, commandBuffer, strongRef, strong, weakRef, weak, world);
            return;
        }
        clashB.ticksRemaining = clashA.ticksRemaining;

        // Strain jitter around the (possibly pushed) anchors, and the midpoint spark.
        Scratch scratch = SCRATCH.get();
        jitter(commandBuffer, a, clashA, scratch, world.getTick());
        jitter(commandBuffer, b, clashB, scratch, world.getTick());
        if (strong.clashParticle != null && --strong.particleCooldown <= 0)
        {
            strong.particleCooldown = Math.max(1, Math.round(strong.particleSeconds * world.getTps()));
            Vector3d mid = scratch.mid.set(clashA.anchor).add(clashB.anchor).mul(0.5);
            Vfx.spawnWorld(commandBuffer, null, mid, strong.clashParticle, 0f, 0f, 0f, 1.0f, null, 0f, PARTICLE_RANGE);
        }
    }

    private static void jitter(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self, ClashBehavior clash,
                               Scratch scratch, long tick)
    {
        TransformComponent transform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
        if (transform == null) return;
        Vector3d pos = scratch.point.set(clash.anchor);
        if (clash.jitter > 0.0f)
        {
            XorShiftRandom rng = scratch.rng;
            rng.seed(tick * 0xBF58476D1CE4E5B9L ^ (self.getIndex() * 0x9E3779B97F4A7C15L | 1L));
            pos.add((rng.nextFloat() * 2.0f - 1.0f) * clash.jitter,
                    (rng.nextFloat() * 2.0f - 1.0f) * clash.jitter,
                    (rng.nextFloat() * 2.0f - 1.0f) * clash.jitter);
        }
        transform.setPosition(pos);
    }

    // ---- resolutions -------------------------------------------------------

    /** The stronger side wins: loser despawns, winner snaps to its anchor and resumes flight. */
    private void resolveWin(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> winner,
                            ClashBehavior winnerClash, Ref<EntityStore> loser, ClashBehavior loserClash, double ratio, World world)
    {
        logger.at(java.util.logging.Level.INFO).log(String.format(
            "[clash] win: %.0f vs %.0f (x%.2f) — loser despawned, winner resumes", winnerClash.clashPower, loserClash.clashPower, ratio));
        publish(commandBuffer, winner, winnerClash, loserClash.clashPower, ratio, -1.0, 0.0, world.getTick());
        runList(store, commandBuffer, winner, winnerClash, winnerClash.onWin, loser);
        signal(commandBuffer, winner, winnerClash, loser, SIGNAL_WIN, ratio);
        detonateLoser(store, commandBuffer, loser, loserClash, winner, winnerClash, ratio, world);
        release(commandBuffer, winner, winnerClash, world);
    }

    /** Stalemate: one shared sphere of AoE damage at the midpoint, both projectiles gone. */
    private void resolveExplosion(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                  Ref<EntityStore> strongRef, ClashBehavior strong, Ref<EntityStore> weakRef,
                                  ClashBehavior weak, World world)
    {
        double amount = (strong.explodeMode == ClashBehavior.ExplodeMode.Sum
            ? strong.clashPower + weak.clashPower
            : Math.max(strong.clashPower, weak.clashPower)) * strong.explodeScale;
        // Power-scaled blast: base radius grows with the explosion's damage, capped.
        double radius = Math.max(strong.explodeRadius.get(strong.clashLevel), weak.explodeRadius.get(weak.clashLevel))
            + strong.radiusPerPower * amount;
        radius = Math.min(radius, strong.maxExplodeRadius.get(strong.clashLevel));

        Scratch scratch = SCRATCH.get();
        Vector3d mid = scratch.mid.set(strong.anchor).add(weak.anchor).mul(0.5);

        // Whatever happens inside (a bad particle id, a damage-pipeline surprise), the pair must
        // resolve — otherwise the expired countdown re-fires every tick and the orbs hang forever.
        try
        {
            // Publish first so the OnStalemate lists (and signal listeners) can read the numbers,
            // then let the authored actions fire their VFX/sound at the still-frozen anchors.
            double ratio = ratio(strong.clashPower, weak.clashPower);
            publish(commandBuffer, strongRef, strong, weak.clashPower, ratio, amount, radius, world.getTick());
            publish(commandBuffer, weakRef, weak, strong.clashPower, ratio, amount, radius, world.getTick());
            runList(store, commandBuffer, strongRef, strong, strong.onStalemate, weakRef);
            runList(store, commandBuffer, weakRef, weak, weak.onStalemate, strongRef);
            signal(commandBuffer, strongRef, strong, weakRef, SIGNAL_STALEMATE, 1.0);
            signal(commandBuffer, weakRef, weak, strongRef, SIGNAL_STALEMATE, 1.0);

            int struck = explode(store, commandBuffer, strongRef, strong, weakRef, mid, amount, radius);

            trace(store, commandBuffer, strongRef, weakRef, String.format(
                "clash stalemate: exploded for %.0f in r=%.1f, %d entit%s hit", amount, radius, struck, struck == 1 ? "y" : "ies"));
            if (AbilityDebug.enabled()) AbilityDebug.sphere(world, mid, (float) radius, DebugUtils.COLOR_RED);
        }
        finally
        {
            clear(strong);
            clear(weak);
            if (strongRef.isValid()) commandBuffer.removeEntity(strongRef, RemoveReason.REMOVE);
            if (weakRef.isValid()) commandBuffer.removeEntity(weakRef, RemoveReason.REMOVE);
        }
    }

    /**
     * One sphere of AoE damage through the engine pipeline, attributed to {@code sourceRef}'s
     * construct context (owner as caster when alive — the ConstructActions convention). Both
     * clashing projectiles are excluded; returns the number of entities struck. An authored action
     * may already have despawned the source (its Despawn) — then there is no attribution anchor
     * left and the blast is skipped.
     */
    private static int explode(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                               Ref<EntityStore> sourceRef, ClashBehavior source, Ref<EntityStore> opponent,
                               Vector3d center, double amount, double radius)
    {
        if (amount <= 0.0 || sourceRef == null || !sourceRef.isValid()) return 0;

        Scratch scratch = SCRATCH.get();
        List<Ref<EntityStore>> candidates = scratch.candidates;
        candidates.clear();
        EntityScan.nearby(commandBuffer, center, radius, EntityScan.Scope.Tangible, candidates);
        if (candidates.isEmpty()) return 0;

        ProjectileBehavior projectile = commandBuffer.getComponent(sourceRef, ProjectileBehavior.componentType());
        Construct tag = commandBuffer.getComponent(sourceRef, Construct.getComponentType());
        if (projectile == null || projectile.program == null || tag == null) return 0;

        Ref<EntityStore> owner = tag.owner(store);
        Ref<EntityStore> caster = owner != null && owner.isValid() ? owner : sourceRef;
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        ctx.begin(store, commandBuffer, caster, projectile.program.program, source.clashLevel, tag.castId);
        ctx.self = sourceRef;
        int struck = 0;
        try
        {
            for (int i = 0; i < candidates.size(); i++)
            {
                Ref<EntityStore> target = candidates.get(i);
                if (AbilityContext.sameEntity(target, sourceRef) || AbilityContext.sameEntity(target, opponent)) continue;
                commandBuffer.invoke(target, AbilityDamage.build(ctx, target, source.explodeCause, (float) amount));
                struck++;
            }
        }
        finally
        {
            pool.release(ctx);
        }
        return struck;
    }

    /** The loser's pop: damage from its OWN power x LoseExplodeScale, in a proportionally smaller sphere. */
    private static double loseAmount(ClashBehavior loser)
    {
        return loser.clashPower * loser.loseExplodeScale;
    }

    private static double loseRadius(ClashBehavior loser, double amount)
    {
        double radius = loser.explodeRadius.get(loser.clashLevel) * loser.loseExplodeScale + loser.radiusPerPower * amount;
        return Math.min(radius, loser.maxExplodeRadius.get(loser.clashLevel));
    }

    /**
     * Detonates and despawns the losing projectile (win/dominate resolutions): publish → OnLose
     * actions → lose signal → the small built-in blast at its anchor. The finally guarantees the
     * despawn — a throw inside must never leave a suspended, partnerless orphan hanging.
     */
    private void detonateLoser(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                               Ref<EntityStore> loser, ClashBehavior loserClash, Ref<EntityStore> winner,
                               ClashBehavior winnerClash, double ratio, World world)
    {
        double amount = loseAmount(loserClash);
        double radius = loseRadius(loserClash, amount);
        try
        {
            publish(commandBuffer, loser, loserClash, winnerClash.clashPower, ratio, amount, radius, world.getTick());
            runList(store, commandBuffer, loser, loserClash, loserClash.onLose, winner);
            signal(commandBuffer, loser, loserClash, winner, SIGNAL_LOSE, ratio);
            int struck = explode(store, commandBuffer, loser, loserClash, winner, loserClash.anchor, amount, radius);
            if (amount > 0.0)
            {
                logger.at(java.util.logging.Level.INFO).log(String.format(
                    "[clash] loser detonated for %.0f in r=%.1f, %d hit", amount, radius, struck));
                if (AbilityDebug.enabled()) AbilityDebug.sphere(world, loserClash.anchor, (float) radius, DebugUtils.COLOR_OLIVE);
            }
        }
        finally
        {
            clear(loserClash);
            if (loser.isValid()) commandBuffer.removeEntity(loser, RemoveReason.REMOVE);
        }
    }

    /** Unlocks one survivor: back to its anchor, suspension lifted, flight resumes on its old velocity. */
    private static void release(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self, ClashBehavior clash, World world)
    {
        TransformComponent transform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
        if (transform != null) transform.setPosition(clash.anchor);
        SuspensionOps.resume(commandBuffer, self, CLASH_MASK, world.getTick(), world.getTps());
        clear(clash);
    }

    private static void clear(ClashBehavior clash)
    {
        clash.partner = null;
        clash.ticksRemaining = 0;
        clash.particleCooldown = 0;
    }

    // ---- helpers -----------------------------------------------------------

    /** Publishes the clash numbers into the construct's AbilityData (created if absent) for its action lists. */
    private static void publish(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self, ClashBehavior clash,
                                double opponentPower, double ratio, double damage, double radius, long tick)
    {
        if (self == null || !self.isValid()) return;
        AbilityData data = commandBuffer.getComponent(self, AbilityData.getComponentType());
        if (data == null) data = commandBuffer.getResource(PendingComponents.getResourceType())
            .ensure(commandBuffer, self, AbilityData.getComponentType(), tick);
        data.setNumber(KEY_POWER, clash.clashPower);
        data.setNumber(KEY_OPPONENT_POWER, opponentPower);
        data.setNumber(KEY_RATIO, Double.isFinite(ratio) ? ratio : 0.0);
        if (damage >= 0.0)
        {
            data.setNumber(KEY_DAMAGE, damage);
            data.setNumber(KEY_RADIUS, radius);
        }
    }

    /** Runs one of the behavior's transition lists on the construct, the opponent seeded as the target. */
    private static void runList(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> self, ClashBehavior clash, ActionList list, Ref<EntityStore> opponent)
    {
        if (clash.program == null || list == null || list.isEmpty()) return;
        if (self == null || !self.isValid()) return;
        ConstructActions.run(store, commandBuffer, self, clash.program, list,
            opponent != null && opponent.isValid() ? opponent : null);
    }

    /** The live PowerKey number off the construct's AbilityData, else the authored Power scale. */
    private static double resolvePower(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self, ClashBehavior clash)
    {
        double fallback = clash.power.get(clash.clashLevel);
        return clash.powerKeyIndex >= 0 ? AbilityData.read(commandBuffer, self, clash.powerKeyIndex, fallback) : fallback;
    }

    private static double ratio(double strong, double weak)
    {
        if (weak <= 0.0) return Double.POSITIVE_INFINITY;
        return strong / weak;
    }

    /**
     * Transition telemetry: always logged to the server console (transitions are rare), plus a chat
     * line to both owners while {@code /aaf debug} is on — so a playtest sees lock/win/stalemate
     * verdicts without console access.
     */
    private static void trace(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                              Ref<EntityStore> a, Ref<EntityStore> b, String text)
    {
        logger.at(java.util.logging.Level.INFO).log("[clash] " + text);
        if (!AbilityDebug.enabled()) return;
        chat(store, commandBuffer, a, text);
        chat(store, commandBuffer, b, text);
    }

    private static void chat(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                             Ref<EntityStore> construct, String text)
    {
        if (construct == null || !construct.isValid()) return;
        Construct tag = commandBuffer.getComponent(construct, Construct.getComponentType());
        Ref<EntityStore> owner = tag != null ? tag.owner(store) : null;
        if (owner == null || !owner.isValid()) return;
        PlayerRef player = commandBuffer.getComponent(owner, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw("[aaf] " + text));
    }

    /** One clash signal on {@code target}, the other projectile as emitter (its SignalListener target seed). */
    private static void signal(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> target, ClashBehavior clash,
                               Ref<EntityStore> opponent, String id, double ratio)
    {
        if (!clash.signals || target == null || !target.isValid()) return;
        ClashBehavior opponentClash = opponent != null && opponent.isValid()
            ? commandBuffer.getComponent(opponent, CLASH_TYPE) : null;
        Construct opponentTag = opponent != null && opponent.isValid()
            ? commandBuffer.getComponent(opponent, Construct.getComponentType()) : null;
        Map<String, Double> data = Map.of(
            "ClashPower", clash.clashPower,
            "ClashOpponentPower", opponentClash != null ? opponentClash.clashPower : 0.0,
            "ClashRatio", Double.isFinite(ratio) ? ratio : 0.0);
        commandBuffer.invoke(target, new AbilitySignalEvent(id, data, opponent,
            opponentTag != null ? opponentTag.abilityId : null));
    }
}
