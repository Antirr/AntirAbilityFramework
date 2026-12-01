package me.antir.abilityframework.builtin.ability.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.asset.builder.validators.StringNotEmptyValidator;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase;
import com.hypixel.hytale.server.npc.instructions.Sensor;

import javax.annotation.Nonnull;

/**
 * Role sensor {@code AbilityFlag}: matches while an entity-scoped ability data key is set.
 *
 * <pre>{@code
 * "Sensor": { "Type": "AbilityFlag", "Key": "JustParried" }
 * "Sensor": { "Type": "AbilityFlag", "Key": "BlackFlashStreak", "MinValue": 2 }
 * }</pre>
 */
public class BuilderSensorAbilityFlag extends BuilderSensorBase
{
    protected final StringHolder key = new StringHolder();
    protected final DoubleHolder minValue = new DoubleHolder();
    protected final StringHolder targetSlot = new StringHolder();

    @Nonnull
    @Override
    public Builder<Sensor> readConfig(@Nonnull JsonElement data)
    {
        this.requireString(data, "Key", this.key, StringNotEmptyValidator.get(),
            BuilderDescriptorState.Stable, "The data key name, exactly as the ability that writes it spelled it", null);
        this.getDouble(data, "MinValue", this.minValue, 0.0, null,
            BuilderDescriptorState.Stable, "Only at this value or above; unauthored means \"set at all\"", null);
        this.getString(data, "TargetSlot", this.targetSlot, "", null,
            BuilderDescriptorState.Stable, "Read a marked target's blackboard instead of this NPC's own", null);
        return this;
    }

    @Nonnull
    @Override
    public Sensor build(@Nonnull BuilderSupport builderSupport) {
        return new SensorAbilityFlag(this, builderSupport);
    }

    public String getKey(@Nonnull BuilderSupport s) { return this.key.get(s.getExecutionContext()); }

    public double getMinValue(@Nonnull BuilderSupport s) { return this.minValue.get(s.getExecutionContext()); }

    /** Resolved marked-target slot index, or -1 to read this NPC. */
    public int getTargetSlot(@Nonnull BuilderSupport s)
    {
        String name = this.targetSlot.get(s.getExecutionContext());
        return name == null || name.isEmpty() ? -1 : s.getTargetSlot(name);
    }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Matches while an ability data key is set";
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
