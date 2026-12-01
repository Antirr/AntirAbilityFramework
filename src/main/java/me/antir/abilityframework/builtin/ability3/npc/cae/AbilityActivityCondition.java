package me.antir.abilityframework.builtin.ability3.npc.cae;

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
import me.antir.abilityframework.builtin.ability3.core.query.EntityScan;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilities;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * CAE condition {@code AbilityActivity}: utility 1 while the evaluation target
 * ({@code Of: "Target"}, default), the NPC itself ({@code "Self"}), or anyone within
 * {@code Range} ({@code "Nearby"}) is charging / channeling / running a matching
 * ability. The move-selection twin of the {@code AbilityActivity} role sensor —
 * gate a counter-domain option on the enemy's domain charge, or suppress openers
 * while the target is mid-channel.
 */
public class AbilityActivityCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityActivityCondition> CODEC = BuilderCodec.builder(
            AbilityActivityCondition.class, AbilityActivityCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while the target (or Self/Nearby entities) is charging, channeling, or running a matching AAF ability.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("Only match this ability id (empty = any / tag-filtered).")
        .add()
        .<String>append(new KeyedCodec<>("Tag", Codec.STRING), (c, s) -> c.tag = s, c -> c.tag)
        .documentation("Match any ability carrying this tag (empty = id-filtered / any).")
        .add()
        .<String>append(new KeyedCodec<>("Phase", Codec.STRING), (c, s) -> c.phase = s, c -> c.phase)
        .documentation("Cast phase to match: Charging, Channeling, Active, or Any (default).")
        .add()
        .<String>append(new KeyedCodec<>("Of", Codec.STRING), (c, s) -> c.of = s, c -> c.of)
        .documentation("Whose activity to check: Target (default), Self, or Nearby.")
        .add()
        .<Double>append(new KeyedCodec<>("Range", Codec.DOUBLE), (c, d) -> c.range = d, c -> c.range)
        .documentation("Scan radius for Of: Nearby (default 24).")
        .add()
        .build();

    protected String ability = "";
    protected String tag = "";
    protected String phase = "Any";
    protected String of = "Target";
    protected double range = 24.0;

    private transient int phaseMask = -1;
    private transient int tagIndex = -2;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        if (phaseMask < 0) phaseMask = NpcAbilities.phaseMaskOf(phase);
        if (tagIndex == -2) tagIndex = tag == null || tag.isEmpty() ? -1 : Tags.intern(tag);

        if (of != null && of.equalsIgnoreCase("Self"))
        {
            return NpcAbilities.activityMatches(commandBuffer, archetypeChunk.getReferenceTo(selfIndex),
                ability, tagIndex, phaseMask);
        }
        if (of != null && of.equalsIgnoreCase("Nearby"))
        {
            Ref<EntityStore> self = archetypeChunk.getReferenceTo(selfIndex);
            TransformComponent transform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
            if (transform == null) return false;
            Vector3d center = new Vector3d(transform.getPosition());
            List<Ref<EntityStore>> nearby = new ArrayList<>();
            EntityScan.nearby(commandBuffer, center, range, EntityScan.Scope.Tangible, nearby);
            for (int i = 0; i < nearby.size(); i++)
            {
                Ref<EntityStore> candidate = nearby.get(i);
                if (AbilityContext.sameEntity(candidate, self)) continue;
                if (NpcAbilities.activityMatches(commandBuffer, candidate, ability, tagIndex, phaseMask)) return true;
            }
            return false;
        }
        if (target == null || !target.isValid()) return false;
        return NpcAbilities.activityMatches(commandBuffer, target, ability, tagIndex, phaseMask);
    }
}
