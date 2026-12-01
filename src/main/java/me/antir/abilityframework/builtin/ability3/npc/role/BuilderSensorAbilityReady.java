package me.antir.abilityframework.builtin.ability3.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.asset.builder.validators.StringNotEmptyValidator;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase;
import com.hypixel.hytale.server.npc.instructions.Sensor;

import javax.annotation.Nonnull;

/**
 * Role sensor {@code AbilityReady}: matches when the ability would pass the universal
 * cast gates right now (learned/castable unless {@code Forced}, lane free, no charge
 * session in flight, cooldown charge available).
 *
 * <pre>{@code "Sensor": { "Type": "AbilityReady", "Ability": "npc_slam" } }</pre>
 */
public class BuilderSensorAbilityReady extends BuilderSensorBase
{
    protected final StringHolder ability = new StringHolder();
    protected final StringHolder move = new StringHolder();
    protected final BooleanHolder forced = new BooleanHolder();

    @Nonnull
    @Override
    public Builder<Sensor> readConfig(@Nonnull JsonElement data)
    {
        this.requireString(data, "Ability", this.ability, StringNotEmptyValidator.get(),
            BuilderDescriptorState.Stable, "The framework ability id to check", null);
        this.getString(data, "Move", this.move, "", null,
            BuilderDescriptorState.Stable, "Check one authored move's gates instead of the main timeline's", null);
        this.getBoolean(data, "Forced", this.forced, false,
            BuilderDescriptorState.Stable, "Check as a forced cast (skips the learned/unlock gate)", null);
        return this;
    }

    @Nonnull
    @Override
    public Sensor build(@Nonnull BuilderSupport builderSupport) {
        return new SensorAbilityReady(this, builderSupport);
    }

    public String getAbility(@Nonnull BuilderSupport s) { return this.ability.get(s.getExecutionContext()); }

    public String getMove(@Nonnull BuilderSupport s) { return this.move.get(s.getExecutionContext()); }

    public boolean getForced(@Nonnull BuilderSupport s) { return this.forced.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Matches when a framework ability is castable right now";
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
