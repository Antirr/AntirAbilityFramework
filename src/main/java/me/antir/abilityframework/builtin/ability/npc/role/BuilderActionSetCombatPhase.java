package me.antir.abilityframework.builtin.ability.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.IntHolder;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase;
import com.hypixel.hytale.server.npc.instructions.Action;

import javax.annotation.Nonnull;

/**
 * Role action {@code SetCombatPhase}: raises the boss phase latch. A lower or equal phase is ignored unless
 * {@code Reset} is set, so healing back over a threshold never undoes a phase.
 *
 * <pre>{@code
 * { "Type": "SetCombatPhase", "Phase": 2 }
 * { "Type": "SetCombatPhase", "Phase": 1, "Reset": true }
 * }</pre>
 */
public class BuilderActionSetCombatPhase extends BuilderActionBase
{
    protected final IntHolder phase = new IntHolder();
    protected final BooleanHolder reset = new BooleanHolder();

    @Nonnull
    @Override
    public Builder<Action> readConfig(@Nonnull JsonElement data)
    {
        this.getInt(data, "Phase", this.phase, 1, null,
            BuilderDescriptorState.Stable, "The phase to raise to (1 is the opening phase)", null);
        this.getBoolean(data, "Reset", this.reset, false,
            BuilderDescriptorState.Stable, "Set the phase exactly, even downward. For the end of a fight", null);
        return this;
    }

    @Nonnull
    @Override
    public Action build(@Nonnull BuilderSupport builderSupport) {
        return new ActionSetCombatPhase(this, builderSupport);
    }

    public int getPhase(@Nonnull BuilderSupport s) { return this.phase.get(s.getExecutionContext()); }

    public boolean getReset(@Nonnull BuilderSupport s) { return this.reset.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Raises this NPC's combat phase (never lowers it unless Reset)";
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
