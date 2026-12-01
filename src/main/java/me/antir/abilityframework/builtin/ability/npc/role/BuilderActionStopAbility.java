package me.antir.abilityframework.builtin.ability.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase;
import com.hypixel.hytale.server.npc.instructions.Action;

import javax.annotation.Nonnull;

/**
 * Role action {@code StopAbility}: break off what the NPC is doing.
 *
 * <pre>{@code
 * { "Type": "StopAbility" }
 * { "Type": "StopAbility", "Ability": "Reverse_Technique", "Cancel": false }
 * }</pre>
 *
 * <p>{@code Cancel} abandons a held press (a charge aborts instead of firing); {@code Interrupt} ends a
 * running cast with its teardown. Both default on.
 */
public class BuilderActionStopAbility extends BuilderActionBase
{
    protected final StringHolder ability = new StringHolder();
    protected final BooleanHolder cancel = new BooleanHolder();
    protected final BooleanHolder interrupt = new BooleanHolder();
    protected final BooleanHolder force = new BooleanHolder();

    @Nonnull
    @Override
    public Builder<Action> readConfig(@Nonnull JsonElement data)
    {
        this.getString(data, "Ability", this.ability, "", null,
            BuilderDescriptorState.Stable,
            "Only stop this ability (empty stops whatever is running)", null);
        this.getBoolean(data, "Cancel", this.cancel, true,
            BuilderDescriptorState.Stable,
            "Abandon a held press, so a charge aborts instead of firing", null);
        this.getBoolean(data, "Interrupt", this.interrupt, true,
            BuilderDescriptorState.Stable,
            "End a cast that is already running, teardown and all", null);
        this.getBoolean(data, "Force", this.force, false,
            BuilderDescriptorState.Stable,
            "Interrupt even a phase that declared itself uninterruptable", null);
        return this;
    }

    @Nonnull
    @Override
    public Action build(@Nonnull BuilderSupport builderSupport) {
        return new ActionStopAbility(this, builderSupport);
    }

    public String getAbility(@Nonnull BuilderSupport s) { return this.ability.get(s.getExecutionContext()); }

    public boolean getCancel(@Nonnull BuilderSupport s) { return this.cancel.get(s.getExecutionContext()); }

    public boolean getInterrupt(@Nonnull BuilderSupport s) { return this.interrupt.get(s.getExecutionContext()); }

    public boolean getForce(@Nonnull BuilderSupport s) { return this.force.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Cancels the NPC's held press and/or interrupts its running cast";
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
