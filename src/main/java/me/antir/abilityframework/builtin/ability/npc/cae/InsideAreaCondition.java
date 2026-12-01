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
 * CAE condition {@code InsideArea}: 1 while Self or the Target stands inside a number of matching
 * construct areas within {@code MinAreas}..{@code MaxAreas} (default 1..unbounded; 2 means a clash).
 *
 * <pre>
 * { "Type": "InsideArea", "Owner": "Other" }
 * { "Type": "InsideArea", "Of": "Target", "Owner": "Self", "Construct": "Blade_Shrine" }
 * { "Type": "InsideArea", "MinAreas": 2, "TrueValue": 0.0, "FalseValue": 1.0 }
 * </pre>
 */
public class InsideAreaCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<InsideAreaCondition> CODEC = BuilderCodec.builder(
            InsideAreaCondition.class, InsideAreaCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while Self or the Target stands inside matching construct areas.")
        .<String>append(new KeyedCodec<>("Construct", Codec.STRING), (c, s) -> c.construct = s, c -> c.construct)
        .documentation("Only areas belonging to this construct definition (empty matches any).")
        .add()
        .<String>append(new KeyedCodec<>("Of", Codec.STRING), (c, s) -> c.of = s, c -> c.of)
        .documentation("Who is standing in it: Self (default) or Target.")
        .add()
        .<String>append(new KeyedCodec<>("Owner", Codec.STRING), (c, s) -> c.owner = s, c -> c.owner)
        .documentation("Whose area counts: Any (default), Self, Target, or Other/Enemy for anybody but this NPC.")
        .add()
        .<Integer>append(new KeyedCodec<>("MinAreas", Codec.INTEGER), (c, v) -> c.minAreas = v != null ? v : 1, c -> c.minAreas)
        .documentation("Match at or above this many overlapping areas. Default 1; use 2 for \"standing in a clash\".")
        .add()
        .<Integer>append(new KeyedCodec<>("MaxAreas", Codec.INTEGER), (c, v) -> c.maxAreas = v != null ? v : Integer.MAX_VALUE, c -> c.maxAreas)
        .documentation("Match at or below this many overlapping areas. Default unbounded.")
        .add()
        .<Double>append(new KeyedCodec<>("Range", Codec.DOUBLE), (c, d) -> c.range = d != null ? d : 64.0, c -> c.range)
        .documentation("How far to look for areas, in blocks. Default 64.")
        .add()
        .<Double>append(new KeyedCodec<>("MinAgeSeconds", Codec.DOUBLE), (c, d) -> c.minAgeSeconds = d, c -> c.minAgeSeconds)
        .documentation("Only count an area whose construct has been standing at least this long. The stand-in for \"is it "
            + "finished\": an area sweeps from the moment its construct spawns, which is right for being caught by a "
            + "dome as it closes and wrong for deciding whether to answer a formed one.")
        .add()
        .build();

    private static final int UNRESOLVED = Integer.MIN_VALUE;

    protected String construct = "";
    protected String of = "Self";
    protected String owner = "Any";
    protected int minAreas = 1;
    protected int maxAreas = Integer.MAX_VALUE;
    protected double range = 64.0;
    protected double minAgeSeconds;

    private transient int definition = UNRESOLVED;
    private transient AreaReads.Owner ownerFilter;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        if (this.definition == UNRESOLVED) this.definition = AreaReads.definitionOf(this.construct);
        if (this.ownerFilter == null) this.ownerFilter = AreaReads.Owner.of(this.owner);

        Ref<EntityStore> self = archetypeChunk.getReferenceTo(selfIndex);
        Ref<EntityStore> subject = "Target".equalsIgnoreCase(this.of) ? target : self;

        int count = AreaReads.areasContaining(commandBuffer, self, subject, target,
            this.definition, this.ownerFilter, this.range, this.minAgeSeconds);
        return count >= this.minAreas && count <= this.maxAreas;
    }
}
