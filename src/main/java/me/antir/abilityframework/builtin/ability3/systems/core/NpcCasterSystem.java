package me.antir.abilityframework.builtin.ability3.systems.core;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;
import me.antir.abilityframework.builtin.ability3.component.NpcCaster;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastRequestEvent;

import javax.annotation.Nonnull;

/**
 * Drives {@link NpcCaster}: on a per-entity jittered cadence, learn-once then push a
 * cast request through the SAME validation funnel players use (busy/cost/condition/
 * cooldown all apply — a request that fails simply fizzles until the next beat).
 * Archetype-scoped: entities without NpcCaster cost nothing.
 */
public final class NpcCasterSystem extends EntityTickingSystem<EntityStore>
{
    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(NPCComponent.getComponentType(), NpcCaster.getComponentType());
    }

    @Override
    public void tick(float dt, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        NpcCaster caster = archetypeChunk.getComponent(entityIdx, NpcCaster.getComponentType());
        if (caster == null || caster.abilityIds.length == 0) return;

        World world = store.getExternalData().getWorld();
        long now = world.getTick();
        Ref<EntityStore> self = archetypeChunk.getReferenceTo(entityIdx);

        if (caster.nextCastTick == 0)
        {
            // First sight: desync the pack by starting each member at a random phase.
            caster.nextCastTick = now + 1 + delayTicks(caster, world.getTps(), mix(now, self.getIndex()));
            return;
        }
        if (now < caster.nextCastTick) return;

        float roll = mix(now, self.getIndex());
        caster.nextCastTick = now + delayTicks(caster, world.getTps(), roll);

        if (!caster.learned)
        {
            caster.learned = true;
            for (String abilityId : caster.abilityIds) {
                AbilityApi.learn(commandBuffer, self, abilityId, caster.level);
            }
        }

        if (caster.useChance < 1.0f && roll > caster.useChance) return;
        String abilityId = caster.abilityIds[(int) (mix(now, ~self.getIndex()) * caster.abilityIds.length) % caster.abilityIds.length];
        AbilityApi.requestCast(commandBuffer, self, abilityId, AbilityCastRequestEvent.Origin.AI);
    }

    private static long delayTicks(NpcCaster caster, int tps, float roll)
    {
        float seconds = Math.max(0.05f, caster.intervalSeconds + caster.jitterSeconds * roll);
        return Math.max(1, Math.round(seconds * tps));
    }

    /** Deterministic tick+entity hash in [0, 1) — no allocation, no shared RNG state. */
    private static float mix(long tick, int salt)
    {
        long z = tick * 0x9E3779B97F4A7C15L + salt * 0xC2B2AE3D27D4EB4FL;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= z >>> 31;
        return (z >>> 40) / (float) (1 << 24);
    }
}
