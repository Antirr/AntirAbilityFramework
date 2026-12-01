package me.antir.abilityframework.builtin.ability.npc.cae;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.decisionmaker.core.EvaluationContext;
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.SimpleCondition;
import me.antir.abilityframework.builtin.ability.npc.AreaReads;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code ConstructActive}: 1 while a matching construct stands nearby ({@code InsideArea}
 * asks whether you are in it).
 *
 * <pre>
 * // do not open a second one
 * { "Type": "ConstructActive", "Construct": "Blade_Shrine", "Owner": "Self",
 *   "TrueValue": 0.0, "FalseValue": 1.0 }
 * { "Type": "ConstructActive", "Owner": "Self", "MinAgeSeconds": 8 }
 * { "Type": "ConstructActive", "Construct": "Domain_Field", "Owner": "Other", "Range": 40 }
 * </pre>
 */
public class ConstructActiveCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<ConstructActiveCondition> CODEC = BuilderCodec.builder(
            ConstructActiveCondition.class, ConstructActiveCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while a matching construct is standing within range.")
        .<String>append(new KeyedCodec<>("Construct", Codec.STRING), (c, s) -> c.construct = s, c -> c.construct)
        .documentation("The construct definition id to look for (empty matches any).")
        .add()
        .<String>append(new KeyedCodec<>("Owner", Codec.STRING), (c, s) -> c.owner = s, c -> c.owner)
        .documentation("Whose construct counts: Any (default), Self, Target, or Other/Enemy for anybody but this NPC.")
        .add()
        .<Double>append(new KeyedCodec<>("Range", Codec.DOUBLE), (c, d) -> c.range = d != null ? d : 64.0, c -> c.range)
        .documentation("How far to look, in blocks. Default 64.")
        .add()
        .<Double>append(new KeyedCodec<>("MinAgeSeconds", Codec.DOUBLE), (c, d) -> c.minAgeSeconds = d, c -> c.minAgeSeconds)
        .documentation("Only count one that has stood at least this long. What makes a retraction read as deliberate "
            + "rather than twitchy: an NPC that just raised its dome does not immediately reconsider.")
        .add()
        .build();

    private static final int UNRESOLVED = Integer.MIN_VALUE;

    protected String construct = "";
    protected String owner = "Any";
    protected double range = 64.0;
    protected double minAgeSeconds;

    private transient int definition = UNRESOLVED;
    private transient AreaReads.Owner ownerFilter;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        // Lazily: the construct store may load after the CAE files decode.
        if (this.definition == UNRESOLVED) this.definition = AreaReads.definitionOf(this.construct);
        if (this.ownerFilter == null) this.ownerFilter = AreaReads.Owner.of(this.owner);

        return AreaReads.constructActive(commandBuffer, archetypeChunk.getReferenceTo(selfIndex), target,
            this.definition, this.ownerFilter, this.range, this.minAgeSeconds);
    }
}
