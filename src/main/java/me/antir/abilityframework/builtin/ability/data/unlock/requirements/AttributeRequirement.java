package me.antir.abilityframework.builtin.ability.data.unlock.requirements;

import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability.data.unlock.Signals;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Met when an AntirAttributes attribute is inside a band:
 *
 * <pre>{@code
 * { "Attribute": { "Attribute": "CurseEnergyControl", "AtLeast": 20 } }
 * }</pre>
 *
 * <p>{@code AtLeast} is inclusive, {@code Below} exclusive (as in {@link StatRequirement}). Watches
 * {@code Attribute:<id>}, which raisers must spell as {@code Signals.of(SIGNAL_KIND, id)}.
 */
public final class AttributeRequirement extends BandRequirement
{
    public static final String SIGNAL_KIND = "Attribute";

    private final String signal;

    private AttributeRequirement(String attributeId, @Nullable Float atLeast, @Nullable Float below)
    {
        super(SIGNAL_KIND, attributeId, atLeast, below);
        this.signal = Signals.of(SIGNAL_KIND, attributeId);
    }

    @Nullable
    public static IRequirement compile(@Nullable BsonValue body, AbilityCompile out)
    {
        return compile(body, out, "Attribute", "names no attribute; write"
            + " \"Attribute\": { \"Attribute\": \"CurseEnergyControl\", \"AtLeast\": 20 }", AttributeRequirement::new);
    }

    /** Resolved per test until it lands: attribute assets may load after abilities compile. */
    @Override
    protected int lookup() {
        return EntityAttributeType.getIndex(this.id);
    }

    @Override
    protected boolean isMet(RequirementContext ctx, int index)
    {
        EntityAttributeMap attributes = ctx.component(EntityAttributeMap.getComponentType());
        EntityAttributeValue value = attributes != null ? attributes.get(index) : null;
        return value != null && inBand(value.getCurrent());
    }

    @Override
    public void collectSignals(SignalSink sink) {
        sink.watch(this.signal);
    }
}
