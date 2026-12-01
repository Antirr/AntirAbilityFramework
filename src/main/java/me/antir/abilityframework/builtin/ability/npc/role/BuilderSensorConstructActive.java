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
 * Role sensor {@code ConstructActive}: matches while a matching construct is standing nearby.
 *
 * <pre>{@code
 * "Sensor": { "Type": "ConstructActive", "Construct": "Blade_Shrine", "Owner": "Self" }
 * "Sensor": { "Type": "ConstructActive", "Owner": "Self", "MinAgeSeconds": 8 }
 * }</pre>
 */
public class BuilderSensorConstructActive extends BuilderSensorBase
{
    protected final StringHolder construct = new StringHolder();
    protected final StringHolder owner = new StringHolder();
    protected final DoubleHolder range = new DoubleHolder();
    protected final DoubleHolder minAgeSeconds = new DoubleHolder();
    protected final StringHolder targetSlot = new StringHolder();

    @Nonnull
    @Override
    public Builder<Sensor> readConfig(@Nonnull JsonElement data)
    {
        this.getString(data, "Construct", this.construct, "", null,
            BuilderDescriptorState.Stable, "The construct definition id to look for (empty matches any)", null);
        this.getString(data, "Owner", this.owner, "Any", null,
            BuilderDescriptorState.Stable,
            "Whose construct counts: Any (default), Self, Target, or Other/Enemy for anybody but this NPC", null);
        this.getDouble(data, "Range", this.range, 64.0, null,
            BuilderDescriptorState.Stable, "How far to look, in blocks", null);
        this.getDouble(data, "MinAgeSeconds", this.minAgeSeconds, 0.0, null,
            BuilderDescriptorState.Stable, "Only count one that has stood at least this long", null);
        this.getString(data, "TargetSlot", this.targetSlot, "LockedTarget", null,
            BuilderDescriptorState.Stable, "Marked-target slot that Owner: Target resolves through", null);
        return this;
    }

    @Nonnull
    @Override
    public Sensor build(@Nonnull BuilderSupport builderSupport) {
        return new SensorConstructActive(this, builderSupport);
    }

    public String getConstruct(@Nonnull BuilderSupport s) { return this.construct.get(s.getExecutionContext()); }

    public String getOwner(@Nonnull BuilderSupport s) { return this.owner.get(s.getExecutionContext()); }

    public double getRange(@Nonnull BuilderSupport s) { return this.range.get(s.getExecutionContext()); }

    public double getMinAgeSeconds(@Nonnull BuilderSupport s) { return this.minAgeSeconds.get(s.getExecutionContext()); }

    /** Resolved marked-target slot index, or -1 when there is none. */
    public int getTargetSlot(@Nonnull BuilderSupport s)
    {
        String name = this.targetSlot.get(s.getExecutionContext());
        return name == null || name.isEmpty() ? -1 : s.getTargetSlot(name);
    }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Matches while a matching construct is standing nearby";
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
