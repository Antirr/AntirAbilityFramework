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
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.ScaledCurveCondition;
import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;
import me.antir.abilityframework.builtin.ability.npc.NpcAbility7;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code AbilityCooldown}: feeds seconds remaining on a cooldown row into a curve, e.g.
 * to press the advantage while the target's counter is down. A never-spent row reads 0.
 *
 * <pre>
 * { "Type": "AbilityCooldown", "Ability": "Combat_Dash", "Of": "Target",
 *   "Curve": { "ResponseCurve": "Linear", "XRange": [0, 8] } }
 * </pre>
 */
public class AbilityCooldownCondition extends ScaledCurveCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityCooldownCondition> CODEC = BuilderCodec.builder(
            AbilityCooldownCondition.class, AbilityCooldownCondition::new, ScaledCurveCondition.ABSTRACT_CODEC)
        .documentation("A scaled curve condition over the seconds left on a cooldown row.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("The ability owning the cooldown row.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("Move", Codec.STRING), (c, s) -> c.move = s, c -> c.move)
        .documentation("Read one move's own row instead of the ability-wide one.")
        .add()
        .<String>append(new KeyedCodec<>("Of", Codec.STRING), (c, s) -> c.of = s, c -> c.of)
        .documentation("Whose cooldowns to read: Self (default) or Target.")
        .add()
        .build();

    private static final int UNRESOLVED = Integer.MIN_VALUE;

    protected String ability;
    protected String move = "";
    protected String of = "Self";

    private transient int key = UNRESOLVED;

    @Override
    protected double getInput(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                              Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                              EvaluationContext context)
    {
        // Interned, not looked up: a never-spent row has no key yet and would otherwise stay unknown.
        if (this.key == UNRESOLVED) this.key = CooldownKeys.move(this.ability, this.move);

        Ref<EntityStore> subject = "Target".equalsIgnoreCase(this.of) ? target : archetypeChunk.getReferenceTo(selfIndex);
        if (subject == null || !subject.isValid()) return Double.MAX_VALUE;
        if (NpcAbility7.owns(this.ability))
            return NpcAbility7.cooldownSeconds(commandBuffer.getStore(), commandBuffer, subject, this.ability, this.move);

        AbilityCooldownsComponent cooldowns = commandBuffer.getComponent(subject, AbilityCooldownsComponent.getComponentType());
        if (cooldowns == null) return 0.0;

        long tick = commandBuffer.getExternalData().getWorld().getTick();
        int tps = Math.max(1, commandBuffer.getExternalData().getWorld().getTps());
        return cooldowns.remaining(this.key, tick, tps) / (double) tps;
    }
}
