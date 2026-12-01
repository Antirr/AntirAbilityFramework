package me.antir.abilityframework.builtin.ability3.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase;
import com.hypixel.hytale.server.npc.instructions.Sensor;

import javax.annotation.Nonnull;

/**
 * Role sensor {@code AbilityCharging}: matches while the NPC has an active charge
 * session (timed or held).
 *
 * <pre>{@code
 * "Sensor": { "Type": "AbilityCharging" }
 * "Sensor": { "Type": "AbilityCharging", "Ability": "npc_slam", "MinHeldSeconds": 2.0 }
 * }</pre>
 */
public class BuilderSensorAbilityCharging extends BuilderSensorBase
{
    protected final StringHolder ability = new StringHolder();
    protected final DoubleHolder minHeldSeconds = new DoubleHolder();

    @Nonnull
    @Override
    public Builder<Sensor> readConfig(@Nonnull JsonElement data)
    {
        this.getString(data, "Ability", this.ability, "", null,
            BuilderDescriptorState.Stable, "Only match a session for this ability (empty = any)", null);
        this.getDouble(data, "MinHeldSeconds", this.minHeldSeconds, 0.0, null,
            BuilderDescriptorState.Stable, "Only match once at least this much charge has accumulated", null);
        return this;
    }

    @Nonnull
    @Override
    public Sensor build(@Nonnull BuilderSupport builderSupport) {
        return new SensorAbilityCharging(this, builderSupport);
    }

    public String getAbility(@Nonnull BuilderSupport s) { return this.ability.get(s.getExecutionContext()); }

    public double getMinHeldSeconds(@Nonnull BuilderSupport s) { return this.minHeldSeconds.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Matches while the NPC is charging an ability";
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
