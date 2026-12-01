package me.antir.abilityframework.builtin.ability.builtin.witness.unlock;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.builtin.witness.Witnessing;
import me.antir.abilityframework.builtin.ability.builtin.witness.components.AbilityWitness;
import me.antir.abilityframework.builtin.ability.builtin.witness.data.WitnessRule;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementText;
import me.antir.abilityframework.builtin.ability.data.unlock.Signals;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocking;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Unlock requirement met once the entity has completed the named {@link WitnessRule}.
 *
 * <pre>{@code
 * { "Witness": "Seen_Endless_Field" }
 * { "Witness": { "Rule": "Seen_Endless_Field" } }
 * }</pre>
 *
 * <ul>
 * <li>Checked by rule name, so completions survive sessions where the rule's plugin is absent.</li>
 * <li>{@link #install} turns each completion into a {@code Witness:<rule>} signal, so the gate opens
 *     on the completing hit without polling.</li>
 * <li>Registered by the witness module, so a build without it reports an unknown requirement kind.</li>
 * </ul>
 */
public final class WitnessRequirement implements IRequirement
{
    public static final String KIND = "Witness";

    private final String ruleName;
    private final String signal;

    public WitnessRequirement(String ruleName)
    {
        this.ruleName = ruleName;
        this.signal = Signals.of(KIND, ruleName);
    }

    /** Registers the kind and the completion listener that wakes it. Called at module setup. */
    public static void install()
    {
        AbilityVocabulary.registerRequirement(KIND, WitnessRequirement::compile);

        // One listener for all rules; the unlock side already indexes gates by signal.
        Witnessing.listen((store, commands, observer, rule) ->
            Unlocking.raise(commands, observer, store.getExternalData().getWorld().getTick(),
                Signals.indexOf(Signals.of(KIND, rule.name()))));
    }

    @Nullable
    public static IRequirement compile(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String rule = config != null ? Bson.str(config, "Rule", "") : Bson.asString(body);
        if (rule == null || rule.isEmpty())
        {
            out.error(KIND, "names no rule; write \"Witness\": \"Some_Rule_Name\"");
            return null;
        }

        // Not validated against the registry: the rule's plugin may just be disabled this session,
        // and reading "not met" survives it coming back.
        return new WitnessRequirement(rule);
    }

    @Override
    public boolean isMet(RequirementContext ctx)
    {
        AbilityWitness witness = ctx.component(AbilityWitness.getComponentType());
        return witness != null && witness.isComplete(this.ruleName);
    }

    @Override
    public void collectSignals(SignalSink sink) {
        sink.watch(this.signal);
    }

    @Override
    public String describe() {
        return "Witnessed: " + RequirementText.pretty(this.ruleName);
    }

    /** The predicate on its own, for callers outside an {@code Unlock} block (e.g. the skill tree). */
    public static boolean isComplete(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                     @Nullable String ruleName)
    {
        if (ref == null || !ref.isValid() || ruleName == null || ruleName.isEmpty()) return false;

        AbilityWitness witness = access.getComponent(ref, AbilityWitness.getComponentType());
        return witness != null && witness.isComplete(ruleName);
    }

    @Override
    public String toString() {
        return "Witness{" + this.ruleName + "}";
    }
}
