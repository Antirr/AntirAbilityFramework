package me.antir.abilityframework.builtin.ability.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.asset.builder.validators.StringNotEmptyValidator;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase;
import com.hypixel.hytale.server.npc.instructions.Sensor;

import javax.annotation.Nonnull;

/**
 * Role sensor {@code AbilityState}: matches while an ability's armed stance is {@code State}.
 *
 * <pre>{@code "Sensor": { "Type": "AbilityState", "Ability": "Blue", "State": "Maximum" } }</pre>
 */
public class BuilderSensorAbilityState extends BuilderSensorBase
{
    protected final StringHolder ability = new StringHolder();
    protected final StringHolder state = new StringHolder();

    @Nonnull
    @Override
    public Builder<Sensor> readConfig(@Nonnull JsonElement data)
    {
        this.requireString(data, "Ability", this.ability, StringNotEmptyValidator.get(),
            BuilderDescriptorState.Stable, "The ability whose stance to read", null);
        this.requireString(data, "State", this.state, StringNotEmptyValidator.get(),
            BuilderDescriptorState.Stable, "The stance name to match, as the ability declares it", null);
        return this;
    }

    @Nonnull
    @Override
    public Sensor build(@Nonnull BuilderSupport builderSupport) {
        return new SensorAbilityState(this, builderSupport);
    }

    public String getAbility(@Nonnull BuilderSupport s) { return this.ability.get(s.getExecutionContext()); }

    public String getState(@Nonnull BuilderSupport s) { return this.state.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Matches while an ability's armed stance is the named one";
    }

    @Nonnull
    @Override
    public String getLongDescription() {
        return this.getShortDescription();
    }

    @Nonnull
    @Override
    public BuilderDescriptorState getBuilderDescriptorState() {
        return BuilderDescriptorState.Stable;
    }
}
