package me.antir.abilityframework.builtin.ability.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.asset.builder.validators.StringNotEmptyValidator;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase;
import com.hypixel.hytale.server.npc.instructions.Action;

import javax.annotation.Nonnull;

/**
 * Role action {@code SetAbilityState}: arms one of an ability's stances without casting it.
 *
 * <pre>{@code { "Type": "SetAbilityState", "Ability": "Blue", "State": "Maximum" } }</pre>
 *
 * <p>Runs the stance's {@code OnExit}/{@code OnEnter}. To switch and cast at once, use {@code CastAbility}'s {@code State}.
 */
public class BuilderActionSetAbilityState extends BuilderActionBase
{
    protected final StringHolder ability = new StringHolder();
    protected final StringHolder state = new StringHolder();

    @Nonnull
    @Override
    public Builder<Action> readConfig(@Nonnull JsonElement data)
    {
        this.requireString(data, "Ability", this.ability, StringNotEmptyValidator.get(),
            BuilderDescriptorState.Stable, "The ability whose stance to change", null);
        this.requireString(data, "State", this.state, StringNotEmptyValidator.get(),
            BuilderDescriptorState.Stable, "The stance name to arm, as the ability declares it", null);
        return this;
    }

    @Nonnull
    @Override
    public Action build(@Nonnull BuilderSupport builderSupport) {
        return new ActionSetAbilityState(this, builderSupport);
    }

    public String getAbility(@Nonnull BuilderSupport s) { return this.ability.get(s.getExecutionContext()); }

    public String getState(@Nonnull BuilderSupport s) { return this.state.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Arms one of an ability's stances";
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
