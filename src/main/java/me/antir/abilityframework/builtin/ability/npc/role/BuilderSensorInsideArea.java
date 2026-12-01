package me.antir.abilityframework.builtin.ability.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.IntHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase;
import com.hypixel.hytale.server.npc.instructions.Sensor;

import javax.annotation.Nonnull;

/**
 * Role sensor {@code InsideArea}: matches while somebody stands inside matching construct areas.
 *
 * <pre>{@code
 * "Sensor": { "Type": "InsideArea", "Owner": "Enemy" }
 * "Sensor": { "Type": "InsideArea", "MinAreas": 2 }
 * "Sensor": { "Type": "InsideArea", "Of": "LockedTarget", "Owner": "Self" }
 * }</pre>
 *
 * <p>Counts overlapping areas; {@code MinAreas} defaults to 1 (2 means a clash).
 */
public class BuilderSensorInsideArea extends BuilderSensorBase
{
    protected final StringHolder construct = new StringHolder();
    protected final StringHolder owner = new StringHolder();
    protected final IntHolder minAreas = new IntHolder();
    protected final IntHolder maxAreas = new IntHolder();
    protected final DoubleHolder range = new DoubleHolder();
    protected final DoubleHolder minAgeSeconds = new DoubleHolder();
    protected final StringHolder of = new StringHolder();
    protected final StringHolder targetSlot = new StringHolder();

    @Nonnull
    @Override
    public Builder<Sensor> readConfig(@Nonnull JsonElement data)
    {
        this.getString(data, "Construct", this.construct, "", null,
            BuilderDescriptorState.Stable, "Only areas belonging to this construct definition (empty matches any)", null);
        this.getString(data, "Owner", this.owner, "Any", null,
            BuilderDescriptorState.Stable,
            "Whose area counts: Any (default), Self, Target, or Other/Enemy for anybody but this NPC", null);
        this.getInt(data, "MinAreas", this.minAreas, 1, null,
            BuilderDescriptorState.Stable, "Match at or above this many overlapping areas; 2 means a clash", null);
        this.getInt(data, "MaxAreas", this.maxAreas, Integer.MAX_VALUE, null,
            BuilderDescriptorState.Stable, "Match at or below this many overlapping areas", null);
        this.getDouble(data, "Range", this.range, 64.0, null,
            BuilderDescriptorState.Stable, "How far to look for areas, in blocks", null);
        this.getDouble(data, "MinAgeSeconds", this.minAgeSeconds, 0.0, null,
            BuilderDescriptorState.Stable,
            "Only count an area whose construct has been standing at least this long — the stand-in for \"is it finished\"", null);
        this.getString(data, "Of", this.of, "", null,
            BuilderDescriptorState.Stable,
            "Marked-target slot whose position to test instead of this NPC's own (empty tests Self)", null);
        this.getString(data, "TargetSlot", this.targetSlot, "LockedTarget", null,
            BuilderDescriptorState.Stable, "Marked-target slot that Owner: Target resolves through", null);
        return this;
    }

    @Nonnull
    @Override
    public Sensor build(@Nonnull BuilderSupport builderSupport) {
        return new SensorInsideArea(this, builderSupport);
    }

    public String getConstruct(@Nonnull BuilderSupport s) { return this.construct.get(s.getExecutionContext()); }

    public String getOwner(@Nonnull BuilderSupport s) { return this.owner.get(s.getExecutionContext()); }

    public int getMinAreas(@Nonnull BuilderSupport s) { return this.minAreas.get(s.getExecutionContext()); }

    public int getMaxAreas(@Nonnull BuilderSupport s) { return this.maxAreas.get(s.getExecutionContext()); }

    public double getRange(@Nonnull BuilderSupport s) { return this.range.get(s.getExecutionContext()); }

    public double getMinAgeSeconds(@Nonnull BuilderSupport s) { return this.minAgeSeconds.get(s.getExecutionContext()); }

    /** Resolved marked-target slot whose position is tested, or -1 to test this NPC. */
    public int getOfSlot(@Nonnull BuilderSupport s)
    {
        String name = this.of.get(s.getExecutionContext());
        return name == null || name.isEmpty() ? -1 : s.getTargetSlot(name);
    }

    /** Resolved marked-target slot for the owner filter, or -1 when there is none. */
    public int getTargetSlot(@Nonnull BuilderSupport s)
    {
        String name = this.targetSlot.get(s.getExecutionContext());
        return name == null || name.isEmpty() ? -1 : s.getTargetSlot(name);
    }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Matches while somebody stands inside matching construct areas";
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
