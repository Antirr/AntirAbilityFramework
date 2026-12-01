package me.antir.abilityframework.builtin.ability.npc.cae;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.validation.Validators;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.decisionmaker.core.EvaluationContext;
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.SimpleCondition;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDefs;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code Marked}: 1 while a mark is worn. Checks authored marks first, then falls
 * through to Java marker components registered under the same name.
 *
 * <pre>
 * { "Type": "Marked", "Marker": "Exposed", "Of": "Target" }
 * { "Type": "Marked", "Marker": "Stagger", "Of": "Self", "TrueValue": 0.0, "FalseValue": 1.0 }
 * { "Type": "Marked", "Marker": "Stacks", "MinStrength": 3 }
 * </pre>
 */
public class MarkedCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<MarkedCondition> CODEC = BuilderCodec.builder(
            MarkedCondition.class, MarkedCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while Self or the Target wears a mark.")
        .<String>append(new KeyedCodec<>("Marker", Codec.STRING), (c, s) -> c.marker = s, c -> c.marker)
        .documentation("The mark's name — an authored marker id, or the name a Java marker was registered under.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("Of", Codec.STRING), (c, s) -> c.of = s, c -> c.of)
        .documentation("Who to look at: Self (default) or Target.")
        .add()
        .<Double>append(new KeyedCodec<>("MinStrength", Codec.DOUBLE), (c, d) -> c.minStrength = d != null ? d : 0.0, c -> c.minStrength)
        .documentation("Only match at this strength or above — the uses left on an authored mark, where a present "
            + "mark with no budget reads 1. Ignored by Java marks, which are present or not.")
        .add()
        .build();

    private static final int UNRESOLVED = Integer.MIN_VALUE;

    protected String marker;
    protected String of = "Self";
    protected double minStrength;

    /** Resolved lazily, never minted. */
    private transient int markerId = UNRESOLVED;
    private transient AbilityVocabulary.ComponentSpec<?> component;
    private transient boolean componentLooked;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        Ref<EntityStore> subject = "Target".equalsIgnoreCase(this.of) ? target : archetypeChunk.getReferenceTo(selfIndex);
        if (subject == null || !subject.isValid()) return false;

        if (this.markerId == UNRESOLVED) this.markerId = MarkerDefs.idOf(this.marker);
        if (this.markerId >= 0)
        {
            long tick = commandBuffer.getExternalData().getWorld().getTick();
            float strength = Marks.strength(commandBuffer, subject, this.markerId, tick);
            // Not worn: fall through so a Java marker with the same name is still reachable.
            if (strength > 0.0f) return strength >= this.minStrength;
        }

        if (!this.componentLooked)
        {
            this.component = AbilityVocabulary.component(this.marker);
            this.componentLooked = this.component != null;
        }
        return this.component != null && commandBuffer.getComponent(subject, this.component.type()) != null;
    }
}
