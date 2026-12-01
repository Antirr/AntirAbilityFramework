package me.antir.abilityframework.builtin.ability3.api.events;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.system.EcsEvent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;

/**
 * A named, data-carrying signal between abilities: emitted by the {@code FireSignal} action
 * onto one or more recipient entities, consumed by each recipient's {@code OnSignal}
 * triggers ({@code TriggerSystems.Signal}). The id is the contract — emitter and listener
 * agree on a spelling; the numeric data entries are copied into the recipient's
 * {@code AbilityData} numbers (verbatim key spellings) before the triggers fire, so the
 * reacting ability's actions read them with FetchValue/&#64;Param like any other blackboard
 * value.
 */
public class AbilitySignalEvent extends EcsEvent
{
    /** The signal's identity — what OnSignal triggers match on (verbatim, case-sensitive). */
    @Nonnull
    public final String id;
    /** Named numeric payload; copied into the recipient's AbilityData numbers. May be empty. */
    @Nonnull
    public final Map<String, Double> data;
    /** The emitting entity (seeds the reacting cast's target buffer), or null. */
    @Nullable
    public final Ref<EntityStore> source;
    /** The emitting ability's id — that ability never triggers on its own signal (no loops). */
    @Nullable
    public final String sourceAbilityId;

    public AbilitySignalEvent(@Nonnull String id, @Nonnull Map<String, Double> data,
                              @Nullable Ref<EntityStore> source, @Nullable String sourceAbilityId)
    {
        this.id = id;
        this.data = data;
        this.source = source;
        this.sourceAbilityId = sourceAbilityId;
    }
}
