package me.antir.abilityframework.builtin.ability.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.IntHolder;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase;
import com.hypixel.hytale.server.npc.instructions.Sensor;

import javax.annotation.Nonnull;

/**
 * Role sensor {@code CombatPhase}: matches while the combat phase latch is within {@code Min..Max}.
 *
 * <pre>{@code
 * "Sensor": { "Type": "CombatPhase", "Max": 1 }
 * "Sensor": { "Type": "CombatPhase", "Min": 3 }
 * }</pre>
 */
public class BuilderSensorCombatPhase extends BuilderSensorBase
{
    protected final IntHolder min = new IntHolder();
    protected final IntHolder max = new IntHolder();

    @Nonnull
    @Override
    public Builder<Sensor> readConfig(@Nonnull JsonElement data)
    {
        this.getInt(data, "Min", this.min, 1, null,
            BuilderDescriptorState.Stable, "Lowest phase that matches", null);
        this.getInt(data, "Max", this.max, Integer.MAX_VALUE, null,
            BuilderDescriptorState.Stable, "Highest phase that matches", null);
        return this;
    }

    @Nonnull
    @Override
    public Sensor build(@Nonnull BuilderSupport builderSupport) {
        return new SensorCombatPhase(this, builderSupport);
    }

    public int getMin(@Nonnull BuilderSupport s) { return this.min.get(s.getExecutionContext()); }

    public int getMax(@Nonnull BuilderSupport s) { return this.max.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Matches while this NPC's combat phase is within Min..Max";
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
