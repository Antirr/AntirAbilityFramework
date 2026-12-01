package me.antir.abilityframework.builtin.ability3.npc.role;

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
 * Role action {@code StopAbility}: aborts the NPC's ability work — cancels a charge
 * session WITHOUT firing and/or completes running channels (their Execute still runs,
 * same as an input release). Optional {@code Ability} filter; empty matches any.
 *
 * <pre>{@code { "Type": "StopAbility" }                                    // stop everything
 * { "Type": "StopAbility", "Ability": "npc_beam", "StopCharge": false }    // end one channel
 * }</pre>
 */
public class BuilderActionStopAbility extends BuilderActionBase
{
    protected final StringHolder ability = new StringHolder();
    protected final BooleanHolder stopCharge = new BooleanHolder();
    protected final BooleanHolder stopChannels = new BooleanHolder();

    @Nonnull
    @Override
    public Builder<Action> readConfig(@Nonnull JsonElement data)
    {
        this.getString(data, "Ability", this.ability, "", null,
            BuilderDescriptorState.Stable, "Only stop this ability (empty = any)", null);
        this.getBoolean(data, "StopCharge", this.stopCharge, true,
            BuilderDescriptorState.Stable, "Cancel a matching charge session without firing", null);
        this.getBoolean(data, "StopChannels", this.stopChannels, true,
            BuilderDescriptorState.Stable, "Complete matching running channels", null);
        return this;
    }

    @Nonnull
    @Override
    public Action build(@Nonnull BuilderSupport builderSupport) {
        return new ActionStopAbility(this, builderSupport);
    }

    public String getAbility(@Nonnull BuilderSupport s) { return this.ability.get(s.getExecutionContext()); }

    public boolean getStopCharge(@Nonnull BuilderSupport s) { return this.stopCharge.get(s.getExecutionContext()); }

    public boolean getStopChannels(@Nonnull BuilderSupport s) { return this.stopChannels.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Cancels the NPC's ability charge and/or ends its running channels";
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
