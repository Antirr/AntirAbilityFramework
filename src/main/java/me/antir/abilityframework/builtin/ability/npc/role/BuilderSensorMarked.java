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
 * Role sensor {@code Marked}: matches while a mark is worn.
 *
 * <pre>{@code
 * "Sensor": { "Type": "Marked", "Marker": "Stagger" }
 * "Sensor": { "Type": "Marked", "Marker": "Exposed", "TargetSlot": "LockedTarget" }
 * }</pre>
 *
 * <p>Finds an authored marker by name, falling back to a Java marker registered under that name.
 */
public class BuilderSensorMarked extends BuilderSensorBase
{
    protected final StringHolder marker = new StringHolder();
    protected final DoubleHolder minStrength = new DoubleHolder();
    protected final StringHolder targetSlot = new StringHolder();

    @Nonnull
    @Override
    public Builder<Sensor> readConfig(@Nonnull JsonElement data)
    {
        this.requireString(data, "Marker", this.marker, StringNotEmptyValidator.get(),
            BuilderDescriptorState.Stable,
            "The mark's name — an authored marker id, or the name a Java marker was registered under", null);
        this.getDouble(data, "MinStrength", this.minStrength, 0.0, null,
            BuilderDescriptorState.Stable,
            "Only at this strength or above — the uses left on an authored mark; ignored by Java marks", null);
        this.getString(data, "TargetSlot", this.targetSlot, "", null,
            BuilderDescriptorState.Stable, "Read a marked target instead of this NPC", null);
        return this;
    }

    @Nonnull
    @Override
    public Sensor build(@Nonnull BuilderSupport builderSupport) {
        return new SensorMarked(this, builderSupport);
    }

    public String getMarker(@Nonnull BuilderSupport s) { return this.marker.get(s.getExecutionContext()); }

    public double getMinStrength(@Nonnull BuilderSupport s) { return this.minStrength.get(s.getExecutionContext()); }

    /** Resolved marked-target slot index, or -1 to read this NPC. */
    public int getTargetSlot(@Nonnull BuilderSupport s)
    {
        String name = this.targetSlot.get(s.getExecutionContext());
        return name == null || name.isEmpty() ? -1 : s.getTargetSlot(name);
    }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Matches while a mark is worn";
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
