package me.antir.abilityframework.builtin.ability.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.IntHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase;
import com.hypixel.hytale.server.npc.instructions.Sensor;

import javax.annotation.Nonnull;

/**
 * Role sensor {@code AbilityReady}: matches while an ability press would pass every cast gate.
 *
 * <pre>{@code "Sensor": { "Type": "AbilityReady", "Ability": "Dismantle" } }</pre>
 */
public class BuilderSensorAbilityReady extends BuilderSensorBase
{
    protected final StringHolder ability = new StringHolder();
    protected final StringHolder move = new StringHolder();
    protected final StringHolder bar = new StringHolder();
    protected final StringHolder input = new StringHolder();
    protected final IntHolder slot = new IntHolder();
    protected final BooleanHolder forced = new BooleanHolder();
    protected final BooleanHolder whileCasting = new BooleanHolder();

    @Nonnull
    @Override
    public Builder<Sensor> readConfig(@Nonnull JsonElement data)
    {
        this.getString(data, "Ability", this.ability, "", null,
            BuilderDescriptorState.Stable,
            "The ability id to check. Omit only when Slot names a loadout slot instead", null);
        this.getString(data, "Move", this.move, "", null,
            BuilderDescriptorState.Stable, "Check this move by name", null);
        this.getString(data, "Input", this.input, "", null,
            BuilderDescriptorState.Stable, "Check the move this button resolves to", null);
        this.getInt(data, "Slot", this.slot, -1, null,
            BuilderDescriptorState.Stable, "Check the loadout slot this press would address", null);
        this.getString(data, "Bar", this.bar, "", null,
            BuilderDescriptorState.Stable, "The bar a Slot check reads; omit for whichever bar is focused", null);
        this.getBoolean(data, "Forced", this.forced, false,
            BuilderDescriptorState.Stable, "Check as a forced press (skips the loadout and the learned gate)", null);
        this.getBoolean(data, "WhileCasting", this.whileCasting, false,
            BuilderDescriptorState.Stable,
            "Match even while the NPC is already mid-cast. Off by default, so a tree cannot stomp its own wind-up", null);
        return this;
    }

    @Nonnull
    @Override
    public Sensor build(@Nonnull BuilderSupport builderSupport) {
        return new SensorAbilityReady(this, builderSupport);
    }

    public String getAbility(@Nonnull BuilderSupport s) { return this.ability.get(s.getExecutionContext()); }

    public String getMove(@Nonnull BuilderSupport s) { return this.move.get(s.getExecutionContext()); }

    public String getBar(@Nonnull BuilderSupport s) { return this.bar.get(s.getExecutionContext()); }

    public String getInput(@Nonnull BuilderSupport s) { return this.input.get(s.getExecutionContext()); }

    public int getSlot(@Nonnull BuilderSupport s) { return this.slot.get(s.getExecutionContext()); }

    public boolean getForced(@Nonnull BuilderSupport s) { return this.forced.get(s.getExecutionContext()); }

    public boolean getWhileCasting(@Nonnull BuilderSupport s) { return this.whileCasting.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Matches while an ability press would pass every cast gate";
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
