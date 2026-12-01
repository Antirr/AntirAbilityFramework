package me.antir.abilityframework.builtin.ability3.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.asset.builder.validators.StringNotEmptyValidator;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase;
import com.hypixel.hytale.server.npc.instructions.Action;

import javax.annotation.Nonnull;

/**
 * Role action {@code CastAbility}: casts a framework ability through the NPC's own
 * ability components (same funnel as players, {@code Origin.AI}).
 *
 * <pre>{@code
 * { "Type": "CastAbility", "Ability": "npc_bolt" }                          // instant
 * { "Type": "CastAbility", "Ability": "npc_slam", "ChargeSeconds": 2.0 }    // charge 2s, then fire
 * { "Type": "CastAbility", "Ability": "npc_slam", "Hold": true,
 *   "MaxChargeSeconds": 4.0 }   // charge until ReleaseAbility/StopAbility (cap auto-fires)
 * }</pre>
 */
public class BuilderActionCastAbility extends BuilderActionBase
{
    protected final StringHolder ability = new StringHolder();
    protected final StringHolder move = new StringHolder();
    protected final DoubleHolder chargeSeconds = new DoubleHolder();
    protected final BooleanHolder hold = new BooleanHolder();
    protected final DoubleHolder maxChargeSeconds = new DoubleHolder();
    protected final BooleanHolder forced = new BooleanHolder();
    protected final StringHolder targetSlot = new StringHolder();

    @Nonnull
    @Override
    public Builder<Action> readConfig(@Nonnull JsonElement data)
    {
        this.requireString(data, "Ability", this.ability, StringNotEmptyValidator.get(),
            BuilderDescriptorState.Stable, "The framework ability id to cast", null);
        this.getString(data, "Move", this.move, "", null,
            BuilderDescriptorState.Stable, "Authored move name to cast instead of the main timeline (requires the ability learned)", null);
        this.getDouble(data, "ChargeSeconds", this.chargeSeconds, 0.0, null,
            BuilderDescriptorState.Stable, "Charge for this many seconds before firing (0 = instant)", null);
        this.getBoolean(data, "Hold", this.hold, false,
            BuilderDescriptorState.Stable, "Charge open-endedly until ReleaseAbility/StopAbility (or MaxChargeSeconds)", null);
        this.getDouble(data, "MaxChargeSeconds", this.maxChargeSeconds, 0.0, null,
            BuilderDescriptorState.Stable, "Hold mode: auto-release at this cap (0 = unlimited)", null);
        this.getBoolean(data, "Forced", this.forced, false,
            BuilderDescriptorState.Stable, "Skip the learned/unlock gate (item-bound cast semantics)", null);
        this.getString(data, "TargetSlot", this.targetSlot, "LockedTarget", null,
            BuilderDescriptorState.Stable, "Marked-target slot the cast aims at (empty = no aim snap)", null);
        return this;
    }

    @Nonnull
    @Override
    public Action build(@Nonnull BuilderSupport builderSupport) {
        return new ActionCastAbility(this, builderSupport);
    }

    public String getAbility(@Nonnull BuilderSupport s) { return this.ability.get(s.getExecutionContext()); }

    public String getMove(@Nonnull BuilderSupport s) { return this.move.get(s.getExecutionContext()); }

    public double getChargeSeconds(@Nonnull BuilderSupport s) { return this.chargeSeconds.get(s.getExecutionContext()); }

    public boolean getHold(@Nonnull BuilderSupport s) { return this.hold.get(s.getExecutionContext()); }

    public double getMaxChargeSeconds(@Nonnull BuilderSupport s) { return this.maxChargeSeconds.get(s.getExecutionContext()); }

    public boolean getForced(@Nonnull BuilderSupport s) { return this.forced.get(s.getExecutionContext()); }

    /** Resolved marked-target slot index for the aim snap, or {@code -1} when disabled. */
    public int getTargetSlot(@Nonnull BuilderSupport s)
    {
        String name = this.targetSlot.get(s.getExecutionContext());
        return name == null || name.isEmpty() ? -1 : s.getTargetSlot(name);
    }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Casts a framework ability (instant, timed charge, or held charge)";
    }

    @Nonnull
    @Override
    public String getLongDescription() {
        return "Starts a framework ability cast through the NPC's learned abilities: instant, charged for a fixed time, or held open-endedly until released";
    }

    @Nonnull
    @Override
    public BuilderDescriptorState getBuilderDescriptorState() {
        return BuilderDescriptorState.Stable;
    }
}
