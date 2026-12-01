package me.antir.abilityframework.builtin.ability.npc.cae;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.decisionmaker.core.EvaluationContext;
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.SimpleCondition;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.npc.NpcAbilities;
import me.antir.abilityframework.data.Tags;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * CAE condition {@code AbilityActivity}: 1 while somebody is running a matching cast.
 * {@code Phase} is the authored tag on the parked instruction (windup, charge, delay and channel are
 * all the same component).
 *
 * <pre>
 * { "Type": "AbilityActivity", "Of": "Target", "Tag": "CombatCard" }
 * // do not open a second channel while one runs
 * { "Type": "AbilityActivity", "Of": "Self", "Ability": "Reverse_Technique",
 *   "TrueValue": 0.0, "FalseValue": 1.0 }
 * // anyone nearby more than half through a domain chant
 * { "Type": "AbilityActivity", "Of": "Nearby", "Range": 40, "Tag": "Domain",
 *   "Phase": "Chant", "MinProgress": 0.5 }
 * </pre>
 */
public class AbilityActivityCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityActivityCondition> CODEC = BuilderCodec.builder(
            AbilityActivityCondition.class, AbilityActivityCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while Self, the Target, or anyone Nearby is running a matching cast.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("Only match this ability id (empty matches any).")
        .add()
        .<String>append(new KeyedCodec<>("Tag", Codec.STRING), (c, s) -> c.tag = s, c -> c.tag)
        .documentation("Only match a cast whose ability carries this tag (empty matches any).")
        .add()
        .<String>append(new KeyedCodec<>("Phase", Codec.STRING), (c, s) -> c.phase = s, c -> c.phase)
        .documentation("Only while parked on the phase carrying this authored tag — Chant, Windup, Channel, whatever "
            + "the ability spelled. Empty matches any phase, and matches a cast that is not parked at all.")
        .add()
        .<Double>append(new KeyedCodec<>("MinProgress", Codec.DOUBLE), (c, d) -> c.minProgress = d, c -> c.minProgress)
        .documentation("Only once the parked phase is at least this far through, 0..1.")
        .add()
        .<Double>append(new KeyedCodec<>("MaxProgress", Codec.DOUBLE), (c, d) -> c.maxProgress = d != null ? d : 1.0, c -> c.maxProgress)
        .documentation("Only while the parked phase is at most this far through, 0..1. Default 1.")
        .add()
        .<String>append(new KeyedCodec<>("Of", Codec.STRING), (c, s) -> c.of = s, c -> c.of)
        .documentation("Whose activity to read: Target (default), Self, or Nearby.")
        .add()
        .<Double>append(new KeyedCodec<>("Range", Codec.DOUBLE), (c, d) -> c.range = d != null ? d : 24.0, c -> c.range)
        .documentation("Scan radius for Of: Nearby. Default 24.")
        .add()
        .build();

    protected String ability = "";
    protected String tag = "";
    protected String phase = "";
    protected String of = "Target";
    protected double minProgress;
    protected double maxProgress = 1.0;
    protected double range = 24.0;

    private static final int UNRESOLVED = Integer.MIN_VALUE;

    /** Interned lazily: asset stores may load after the CAE files decode. */
    private transient int tagIndex = UNRESOLVED;
    private transient int phaseTag = UNRESOLVED;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        if (this.tagIndex == UNRESOLVED)
            this.tagIndex = this.tag == null || this.tag.isEmpty() ? -1 : Tags.indexOf(this.tag);
        if (this.phaseTag == UNRESOLVED)
            this.phaseTag = this.phase == null || this.phase.isEmpty()
                ? NpcAbilities.ANY_PHASE : AbilityCast.Duration.TAGS.indexOf(this.phase);

        // An unminted name matches nothing (a negative index would otherwise mean "any").
        if (this.tag != null && !this.tag.isEmpty() && this.tagIndex < 0) return false;
        if (this.phase != null && !this.phase.isEmpty() && this.phaseTag <= NpcAbilities.ANY_PHASE) return false;

        String abilityId = this.ability == null || this.ability.isEmpty() ? null : this.ability;
        float min = (float) this.minProgress;
        float max = (float) this.maxProgress;

        Ref<EntityStore> self = archetypeChunk.getReferenceTo(selfIndex);
        if ("Self".equalsIgnoreCase(this.of))
            return NpcAbilities.activityMatches(commandBuffer, self, abilityId, this.tagIndex, this.phaseTag, min, max);

        if ("Nearby".equalsIgnoreCase(this.of))
        {
            TransformComponent transform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
            if (transform == null) return false;

            List<Ref<EntityStore>> nearby = new ArrayList<>();
            Aim.nearby(commandBuffer, new Vector3d(transform.getPosition()), this.range, nearby);
            for (int i = 0; i < nearby.size(); i++)
            {
                Ref<EntityStore> candidate = nearby.get(i);
                if (candidate.getIndex() == self.getIndex()) continue;
                if (NpcAbilities.activityMatches(commandBuffer, candidate, abilityId, this.tagIndex, this.phaseTag, min, max))
                    return true;
            }
            return false;
        }

        return NpcAbilities.activityMatches(commandBuffer, target, abilityId, this.tagIndex, this.phaseTag, min, max);
    }
}
