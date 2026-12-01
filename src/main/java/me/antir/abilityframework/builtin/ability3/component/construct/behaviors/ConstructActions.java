package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;

/**
 * Runs a compiled action list "on behalf of" a construct: the owner (when alive) is the
 * caster for attribution/stat reads, the construct is ctx.self so block ops, impulses
 * and spawns anchor to it, and the level/seed come from the spawn-time Construct —
 * correct scaling even if the caster died (design doc 8.10). The program MUST be the
 * one that compiled the list (captured at spawn), never re-looked-up by id.
 */
public final class ConstructActions
{
    private ConstructActions() {}

    /** Like {@link #run} but seeding the whole target buffer (e.g. Area WhileInside). */
    public static void runWithTargets(Store<EntityStore> store, CommandBuffer<EntityStore> commands,
                                      Ref<EntityStore> construct, AbilityProgram program, ActionList list,
                                      java.util.List<Ref<EntityStore>> targets)
    {
        run(store, commands, construct, program, list, null, targets, null);
    }

    public static void run(Store<EntityStore> store, CommandBuffer<EntityStore> commands, Ref<EntityStore> construct,
                           AbilityProgram program, ActionList list, Ref<EntityStore> seedTarget)
    {
        run(store, commands, construct, program, list, seedTarget, null, null);
    }

    /** Variant carrying a hit location for the seeded target (projectile impacts). */
    public static void runWithHit(Store<EntityStore> store, CommandBuffer<EntityStore> commands,
                                  Ref<EntityStore> construct, AbilityProgram program, ActionList list,
                                  Ref<EntityStore> seedTarget, org.joml.Vector4d hitLocation)
    {
        run(store, commands, construct, program, list, seedTarget, null, hitLocation);
    }

    private static void run(Store<EntityStore> store, CommandBuffer<EntityStore> commands, Ref<EntityStore> construct,
                            AbilityProgram program, ActionList list, Ref<EntityStore> seedTarget,
                            java.util.List<Ref<EntityStore>> seedTargets, org.joml.Vector4d hitLocation)
    {
        if (program == null || list == null || list.isEmpty() || !construct.isValid()) return;

        Construct tag = commands.getComponent(construct, Construct.getComponentType());
        Ref<EntityStore> owner = tag != null ? tag.owner(store) : null;
        Ref<EntityStore> caster = owner != null && owner.isValid() ? owner : construct;
        int level = tag != null ? tag.casterLevelAtSpawn : 1;
        long castId = tag != null ? tag.castId : 0L;

        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        ctx.begin(store, commands, caster, program, level, castId);
        ctx.self = construct;
        // The construct's charge provenance re-enters as the context's charge fraction
        // (same idea as casterLevelAtSpawn), so Charge conditions and `charge` expressions
        // scale construct-side where the cast's hold state is otherwise out of reach.
        if (tag != null) {
            ctx.chargeFraction = tag.chargeAtSpawn;
            ctx.chargeLevel = tag.chargeLevelAtSpawn;
            // Mix the current tick so successive pulses roll independently (same rule as
            // RunnerOps.beginWakeContext) while replays of the same tick stay deterministic.
            long z = ctx.tick() * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 30)) * 0x94D049BB133111EBL;
            ctx.rng.seed(tag.rngSeed * 0x9E3779B97F4A7C15L ^ castId ^ z);
        }
        if (seedTarget != null && seedTarget.isValid()) {
            ctx.addTarget(seedTarget, hitLocation);
        }
        if (seedTargets != null) {
            for (Ref<EntityStore> target : seedTargets) {
                if (target != null && target.isValid()) {
                    ctx.addTarget(target, null);
                }
            }
        }
        try {
            list.run(ctx);
        } finally {
            pool.release(ctx);
        }
    }
}
