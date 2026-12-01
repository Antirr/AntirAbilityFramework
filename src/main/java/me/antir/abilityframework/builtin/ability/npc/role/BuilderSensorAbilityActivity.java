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
 * Role sensor {@code AbilityActivity}: matches while a matching cast is running.
 *
 * <pre>{@code
 * "Sensor": { "Type": "AbilityActivity", "Ability": "Infinity" }
 * "Sensor": { "Type": "AbilityActivity", "Tag": "Domain", "Phase": "Chant",
 *             "TargetSlot": "LockedTarget", "MinProgress": 0.5 }
 * }</pre>
 *
 * <p>{@code Phase} is the authored tag on the instruction the cast is parked on.
 */
public class BuilderSensorAbilityActivity extends BuilderSensorBase
{
    protected final StringHolder ability = new StringHolder();
    protected final StringHolder tag = new StringHolder();
    protected final StringHolder phase = new StringHolder();
    protected final DoubleHolder minProgress = new DoubleHolder();
    protected final DoubleHolder maxProgress = new DoubleHolder();
    protected final StringHolder targetSlot = new StringHolder();

    @Nonnull
    @Override
    public Builder<Sensor> readConfig(@Nonnull JsonElement data)
    {
        this.getString(data, "Ability", this.ability, "", null,
            BuilderDescriptorState.Stable, "Only match this ability id (empty matches any)", null);
        this.getString(data, "Tag", this.tag, "", null,
            BuilderDescriptorState.Stable, "Only match a cast whose ability carries this tag", null);
        this.getString(data, "Phase", this.phase, "", null,
            BuilderDescriptorState.Stable,
            "Only while parked on the phase carrying this authored tag (empty matches any)", null);
        this.getDouble(data, "MinProgress", this.minProgress, 0.0, null,
            BuilderDescriptorState.Stable, "Only once the parked phase is at least this far through, 0..1", null);
        this.getDouble(data, "MaxProgress", this.maxProgress, 1.0, null,
            BuilderDescriptorState.Stable, "Only while the parked phase is at most this far through, 0..1", null);
        this.getString(data, "TargetSlot", this.targetSlot, "", null,
            BuilderDescriptorState.Stable,
            "Read a marked target's activity instead of this NPC's own (empty reads Self)", null);
        return this;
    }

    @Nonnull
    @Override
    public Sensor build(@Nonnull BuilderSupport builderSupport) {
        return new SensorAbilityActivity(this, builderSupport);
    }

    public String getAbility(@Nonnull BuilderSupport s) { return this.ability.get(s.getExecutionContext()); }

    public String getTag(@Nonnull BuilderSupport s) { return this.tag.get(s.getExecutionContext()); }

    public String getPhase(@Nonnull BuilderSupport s) { return this.phase.get(s.getExecutionContext()); }

    public double getMinProgress(@Nonnull BuilderSupport s) { return this.minProgress.get(s.getExecutionContext()); }

    public double getMaxProgress(@Nonnull BuilderSupport s) { return this.maxProgress.get(s.getExecutionContext()); }

    /** Resolved marked-target slot index, or -1 to read this NPC. */
    public int getTargetSlot(@Nonnull BuilderSupport s)
    {
        String name = this.targetSlot.get(s.getExecutionContext());
        return name == null || name.isEmpty() ? -1 : s.getTargetSlot(name);
    }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Matches while a matching ability cast is running";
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
