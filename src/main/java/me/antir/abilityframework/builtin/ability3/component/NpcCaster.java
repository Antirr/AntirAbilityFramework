package me.antir.abilityframework.builtin.ability3.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.component.construct.AbilitiesInit;

/**
 * Autonomous ability casting for NPCs (design doc 11 / AI hints): the NPC learns the
 * listed abilities into the SAME ability components players use and fires them through the same
 * request funnel ({@code Origin.AI}) on a jittered cadence — one ability runtime, no
 * parallel AI cast path. Targeting is the ability's own business (its queries ray/sweep
 * from the NPC like any caster); gate "don't cast into the air" with a Query cast
 * condition on the ability, the same auto-cancel pattern players get.
 *
 * <p>Attach in code, or on a summon via the {@code "Abilities"} SummonInit
 * ({@link AbilitiesInit}).
 */
public class NpcCaster implements Component<EntityStore>
{
    public String[] abilityIds = new String[0];
    /** Book level the abilities are learned at. */
    public int level = 1;
    public float intervalSeconds = 3.0f;
    /** Extra random delay in [0, jitter) added per cast so packs don't fire in sync. */
    public float jitterSeconds = 1.0f;
    /** Chance a due cast actually fires (the cadence reschedules either way). */
    public float useChance = 1.0f;

    public transient long nextCastTick;
    public transient boolean learned;

    public static ComponentType<EntityStore, NpcCaster> getComponentType() {
        return AbilitiesModule.npcCasterType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        NpcCaster copy = new NpcCaster();
        copy.abilityIds = abilityIds.clone();
        copy.level = level;
        copy.intervalSeconds = intervalSeconds;
        copy.jitterSeconds = jitterSeconds;
        copy.useChance = useChance;
        return copy;
    }
}
