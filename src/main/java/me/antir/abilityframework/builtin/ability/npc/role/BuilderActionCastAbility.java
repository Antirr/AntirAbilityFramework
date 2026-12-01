package me.antir.abilityframework.builtin.ability.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.IntHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase;
import com.hypixel.hytale.server.npc.instructions.Action;

import javax.annotation.Nonnull;

/**
 * Role action {@code CastAbility}: presses an ability button, through the same request a player's
 * button raises.
 *
 * <pre>{@code
 * { "Type": "CastAbility", "Ability": "Dismantle" }
 * { "Type": "CastAbility", "Ability": "Dismantle", "Input": "Secondary", "ChargeSeconds": 1.2 }
 * { "Type": "CastAbility", "Ability": "Infinity", "Hold": true, "MaxChargeSeconds": 6 }
 * { "Type": "CastAbility", "Bar": "Technique", "Slot": 0, "Input": "Primary" }
 * }</pre>
 *
 * <p>A held press keeps the button down until a {@code ReleaseAbility} or {@code StopAbility} node, or
 * {@code MaxChargeSeconds}.
 */
public class BuilderActionCastAbility extends BuilderActionBase
{
    protected final StringHolder ability = new StringHolder();
    protected final StringHolder move = new StringHolder();
    protected final StringHolder state = new StringHolder();
    protected final StringHolder bar = new StringHolder();
    protected final StringHolder input = new StringHolder();
    protected final IntHolder slot = new IntHolder();
    protected final DoubleHolder chargeSeconds = new DoubleHolder();
    protected final BooleanHolder hold = new BooleanHolder();
    protected final DoubleHolder maxChargeSeconds = new DoubleHolder();
    protected final BooleanHolder forced = new BooleanHolder();
    protected final StringHolder targetSlot = new StringHolder();

    @Nonnull
    @Override
    public Builder<Action> readConfig(@Nonnull JsonElement data)
    {
        this.getString(data, "Ability", this.ability, "", null,
            BuilderDescriptorState.Stable,
            "The ability id to cast. Omit only when Slot names a loadout slot to press instead", null);
        this.getString(data, "Move", this.move, "", null,
            BuilderDescriptorState.Stable,
            "Cast this move by name, bypassing the bind table. Prefer Input", null);
        this.getString(data, "Input", this.input, "", null,
            BuilderDescriptorState.Stable,
            "Which button this press means — Primary, Secondary, Use, Pick. Selects among the ability's moves", null);
        this.getInt(data, "Slot", this.slot, -1, null,
            BuilderDescriptorState.Stable,
            "Press this loadout slot instead of naming an ability", null);
        this.getString(data, "Bar", this.bar, "", null,
            BuilderDescriptorState.Stable,
            "The bar a Slot press reads; omit for whichever bar is focused", null);
        this.getString(data, "State", this.state, "", null,
            BuilderDescriptorState.Stable,
            "Arm this stance on the ability before pressing", null);
        this.getDouble(data, "ChargeSeconds", this.chargeSeconds, 0.0, null,
            BuilderDescriptorState.Stable,
            "Hold the button down for this long, then let go (0 = a tap)", null);
        this.getBoolean(data, "Hold", this.hold, false,
            BuilderDescriptorState.Stable,
            "Hold open-endedly until ReleaseAbility or StopAbility (or MaxChargeSeconds)", null);
        this.getDouble(data, "MaxChargeSeconds", this.maxChargeSeconds, 0.0, null,
            BuilderDescriptorState.Stable,
            "Hold mode: let go automatically at this cap (0 = no cap)", null);
        this.getBoolean(data, "Forced", this.forced, false,
            BuilderDescriptorState.Stable,
            "Skip the loadout and the learned gate — item-bound cast semantics", null);
        this.getString(data, "TargetSlot", this.targetSlot, "LockedTarget", null,
            BuilderDescriptorState.Stable,
            "Marked-target slot the cast aims at (empty for no aim snap)", null);
        return this;
    }

    @Nonnull
    @Override
    public Action build(@Nonnull BuilderSupport builderSupport) {
        return new ActionCastAbility(this, builderSupport);
    }

    public String getAbility(@Nonnull BuilderSupport s) { return this.ability.get(s.getExecutionContext()); }

    public String getMove(@Nonnull BuilderSupport s) { return this.move.get(s.getExecutionContext()); }

    public String getState(@Nonnull BuilderSupport s) { return this.state.get(s.getExecutionContext()); }

    public String getBar(@Nonnull BuilderSupport s) { return this.bar.get(s.getExecutionContext()); }

    public String getInput(@Nonnull BuilderSupport s) { return this.input.get(s.getExecutionContext()); }

    public int getSlot(@Nonnull BuilderSupport s) { return this.slot.get(s.getExecutionContext()); }

    public double getChargeSeconds(@Nonnull BuilderSupport s) { return this.chargeSeconds.get(s.getExecutionContext()); }

    public boolean getHold(@Nonnull BuilderSupport s) { return this.hold.get(s.getExecutionContext()); }

    public double getMaxChargeSeconds(@Nonnull BuilderSupport s) { return this.maxChargeSeconds.get(s.getExecutionContext()); }

    public boolean getForced(@Nonnull BuilderSupport s) { return this.forced.get(s.getExecutionContext()); }

    /** Resolved marked-target slot index for the aim snap, or -1 when disabled. */
    public int getTargetSlot(@Nonnull BuilderSupport s)
    {
        String name = this.targetSlot.get(s.getExecutionContext());
        return name == null || name.isEmpty() ? -1 : s.getTargetSlot(name);
    }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Presses an ability button (a tap, a timed hold, or an open-ended hold)";
    }

    @Nonnull
    @Override
    public String getLongDescription() {
        return "Starts an ability press through the NPC's own library and loadout, holding the button down for "
            + "anything charged so the ability's own charge steps run exactly as they do for a player";
    }

    @Nonnull
    @Override
    public BuilderDescriptorState getBuilderDescriptorState() {
        return BuilderDescriptorState.Stable;
    }
}
