package me.antir.abilityframework.builtin.ability.npc.role;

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
 * Role sensor {@code AbilityCharging}: matches while this NPC is holding an ability button down.
 *
 * <pre>{@code "Sensor": { "Type": "AbilityCharging", "Ability": "Dismantle", "MinHeldSeconds": 1.5 } }</pre>
 *
 * <p>About the press, not the running cast ({@code AbilityActivity}).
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
            BuilderDescriptorState.Stable, "Only match a hold of this ability (empty matches any)", null);
        this.getDouble(data, "MinHeldSeconds", this.minHeldSeconds, 0.0, null,
            BuilderDescriptorState.Stable, "Only once the button has been down at least this long", null);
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
        return "Matches while this NPC is holding an ability button down";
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
