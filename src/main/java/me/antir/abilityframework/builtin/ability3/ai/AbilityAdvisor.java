package me.antir.abilityframework.builtin.ability3.ai;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;

/**
 * AI legibility (design doc 7.1): decisions live in the brain (behavior tree, utility
 * selector, boss script); this answers "what could I cast, what is it for, how good is
 * it here". Brains call readyMask → score → submit a cast through the normal funnel.
 * Summons get their own ability components and brain, so recursive casters come free.
 *
 * <p>Cast eligibility PROBES the program's GATE prefix (its leading side-effect-free
 * actions — IAbilityCost checks, guards) with {@code ctx.result} saved and restored: the same
 * actions the cast itself will run, never a parallel condition/cost surface.
 */
public final class AbilityAdvisor
{
    private AbilityAdvisor() {}

    /** Bit per slot (up to 64) that would currently pass the validation funnel. */
    public static long readyMask(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                 Ref<EntityStore> caster)
    {
        int slotCount = AbilityBooks.slotCount(store, caster);
        if (slotCount == 0) return 0L;
        // Mid-cast (a suspended timeline holds the Cast lane) = nothing is ready. Both containers:
        // the timeline is a CastState entry, a Windup/Channel action can also sit on Cast.
        CastState casts = store.getComponent(caster, CastState.getComponentType());
        if (casts != null && casts.laneOccupied(Lanes.CAST)) return 0L;
        Runners runners = store.getComponent(caster, Runners.getComponentType());
        if (runners != null && runners.laneOccupied(Lanes.CAST)) return 0L;
        World world = store.getExternalData().getWorld();
        long tick = world.getTick();
        long mask = 0L;
        int slots = Math.min(64, slotCount);
        for (int slot = 0; slot < slots; slot++) {
            String abilityId = AbilityBooks.abilityId(store, caster, slot);
            AbilityProgram program = AbilityDefinitions.programFor(store, caster, abilityId);
            if (program == null || program.passive || !AbilityBooks.isCastable(store, caster, abilityId, program)) continue;
            int level = Math.min(AbilityBooks.level(store, caster, abilityId), program.maxLevel);
            int cooldownTicks = Math.max(0, Math.round(program.cooldownSeconds.get(level) * world.getTps()));
            AbilityBooks.restoreAfterLoad(store, caster, abilityId, program.cooldownPersistent, tick, world.getTps());
            AbilityBooks.refillCharges(store, caster, abilityId, tick, cooldownTicks, world.getTps());
            if (!AbilityBooks.hasCharge(store, caster, abilityId, program.maxCharges)) continue;
            if (gatePasses(store, commandBuffer, caster, program, level, slot, null)) {
                mask |= 1L << slot;
            }
        }
        return mask;
    }

    /**
     * The compiled AIHints score for using a slot on a target; 0 when hints are absent,
     * the slot is unusable, or a DontUseWhen guard matches.
     */
    public static float score(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                              Ref<EntityStore> caster, int slot, Ref<EntityStore> target)
    {
        String abilityId = AbilityBooks.abilityId(store, caster, slot);
        if (abilityId == null) return 0.0f;
        AbilityProgram program = AbilityDefinitions.programFor(store, caster, abilityId);
        if (program == null || program.aiHints == null) return 0.0f;
        int level = Math.min(AbilityBooks.level(store, caster, abilityId), program.maxLevel);
        if (!gatePasses(store, commandBuffer, caster, program, level, slot, target)) {
            return 0.0f;
        }
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        ctx.begin(store, commandBuffer, caster, program, level, 0L);
        ctx.slot = slot;
        try {
            if (target != null && target.isValid()) ctx.addTarget(target, null);
            // Probe each DontUseWhen guard individually (any PASSING guard = don't use);
            // guards are link-checked side-effect-free, so the probe commits nothing.
            ActionList dontUseWhen = program.aiHints.dontUseWhen();
            for (int i = 0; i < dontUseWhen.size(); i++)
            {
                ctx.clearFailure();
                dontUseWhen.runAt(ctx, i);
                boolean matched = ctx.result == CastResult.OK;
                ctx.clearFailure();
                if (matched) return 0.0f;
            }
            return program.aiHints.score().get(level);
        } finally {
            pool.release(ctx);
        }
    }

    /** Whether a squared distance sits within the slot's preferred range. */
    public static boolean inRange(Store<EntityStore> store, Ref<EntityStore> caster, int slot, double distSq)
    {
        String abilityId = AbilityBooks.abilityId(store, caster, slot);
        if (abilityId == null) return false;
        AbilityProgram program = AbilityDefinitions.programFor(store, caster, abilityId);
        if (program == null) return false;
        float range = program.aiHints != null ? program.aiHints.preferredRange() : 8.0f;
        return distSq <= (double) range * range;
    }

    /**
     * Probes the ability's GATE (the timeline move's leading pure actions) as the cast
     * eligibility check — the exact actions a real cast runs first, so the AI can never
     * diverge from the funnel. The probe restores {@code ctx.result}; the gate is
     * side-effect-free by the compiler's purity check, so nothing commits.
     */
    private static boolean gatePasses(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                      Ref<EntityStore> caster, AbilityProgram program,
                                      int level, int slot, Ref<EntityStore> target)
    {
        AbilityProgram.Move main = program.timeline.length > 0 ? program.timeline[0] : null;
        if (main == null || main.onStart.isEmpty()) return true;
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        ctx.begin(store, commandBuffer, caster, program, level, 0L);
        ctx.slot = slot;
        try {
            if (target != null && target.isValid()) ctx.addTarget(target, null);
            main.runGate(ctx);
            boolean pass = ctx.result == CastResult.OK;
            ctx.clearFailure();
            return pass;
        } finally {
            pool.release(ctx);
        }
    }
}
