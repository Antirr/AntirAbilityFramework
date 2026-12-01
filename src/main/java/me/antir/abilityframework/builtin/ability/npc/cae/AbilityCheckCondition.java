package me.antir.abilityframework.builtin.ability.npc.cae;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.validation.Validators;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.decisionmaker.core.EvaluationContext;
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.SimpleCondition;
import me.antir.abilityframework.builtin.ability.npc.NpcAbility7;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.ExprException;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code AbilityCheck}: an Ability7 condition read in a learned ability's own frame, written
 * exactly as a move's {@code When}. How a pool sequences a technique whose steps live in A7 state rather
 * than in a cooldown: grab the orb once one is out, feed it while it is held.
 *
 * <pre>
 * { "Type": "AbilityCheck", "Ability": "Pull_Orb", "When": "GroupCount(Pull_Orb) > 0" }
 * { "Type": "AbilityCheck", "Ability": "Pull_Orb", "When": "Chant >= 3", "TrueValue": 1.0, "FalseValue": 0.4 }
 * </pre>
 *
 * False for a gen-4 id, an unlearned ability, or text that does not compile (logged once).
 */
public class AbilityCheckCondition extends SimpleCondition
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    @Nonnull
    public static final BuilderCodec<AbilityCheckCondition> CODEC = BuilderCodec.builder(
            AbilityCheckCondition.class, AbilityCheckCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates an Ability7 expression in a learned ability's frame.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("The Ability7 ability whose params, vars and frame the expression reads.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("When", Codec.STRING), (c, s) -> c.when = s, c -> c.when)
        .documentation("The expression, as a move's When would write it.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .build();

    protected String ability;
    protected String when;

    private transient Expr compiled;
    private transient int generation = -1;
    private transient boolean failed;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        if (!NpcAbility7.owns(this.ability)) return false;
        Expr expr = expr();
        return expr != null && NpcAbility7.check(commandBuffer.getStore(), commandBuffer,
            archetypeChunk.getReferenceTo(selfIndex), this.ability, expr);
    }

    /** Compiled once per definitions generation, so an asset reload recompiles against the new slots. */
    private Expr expr()
    {
        int gen = Ability7.definitions().generation();
        if (gen == this.generation) return this.compiled;
        this.generation = gen;
        this.compiled = null;
        try
        {
            this.compiled = NpcAbility7.compileCheck(this.ability, this.when);
        }
        catch (ExprException e)
        {
            if (!this.failed) LOGGER.atWarning().log("AbilityCheck on %s: '%s' does not compile: %s", this.ability, this.when, e.getMessage());
            this.failed = true;
        }
        return this.compiled;
    }
}
