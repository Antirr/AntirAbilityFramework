package me.antir.abilityframework.builtin.ability3.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase;
import com.hypixel.hytale.server.npc.instructions.Sensor;

import javax.annotation.Nonnull;

/**
 * Role sensor {@code AbilityActivity}: matches when another entity is charging,
 * channeling, or running a matching framework ability. Filter by exact id
 * ({@code Ability}) and/or ability tag ({@code Tag}); scope to the NPC ITSELF
 * ({@code Self}), to the marked target ({@code TargetSlot}), or scan everyone within
 * {@code Range}.
 *
 * <p>{@code Self} is the introspective read — "am I already running one of these" — and is
 * what keeps a role from restarting a technique it is mid-channel on. It short-circuits to a
 * single entity, so prefer it over the {@code Range} scan with {@code IncludeSelf}.
 *
 * <pre>{@code
 * "Sensor": { "Type": "AbilityActivity", "Ability": "arcane_endless_field", "Phase": "Charging", "Range": 40 }
 * "Sensor": { "Type": "AbilityActivity", "Tag": "Domain", "Phase": "Any", "TargetSlot": "LockedTarget" }
 * "Sensor": { "Type": "AbilityActivity", "Tag": "Anti-Domain", "Phase": "Channeling", "Self": true }
 * }</pre>
 */
public class BuilderSensorAbilityActivity extends BuilderSensorBase
{
    protected final StringHolder ability = new StringHolder();
    protected final StringHolder tag = new StringHolder();
    protected final StringHolder phase = new StringHolder();
    protected final DoubleHolder range = new DoubleHolder();
    protected final StringHolder targetSlot = new StringHolder();
    protected final BooleanHolder includeSelf = new BooleanHolder();
    protected final BooleanHolder self = new BooleanHolder();

    @Nonnull
    @Override
    public Builder<Sensor> readConfig(@Nonnull JsonElement data)
    {
        this.getString(data, "Ability", this.ability, "", null,
            BuilderDescriptorState.Stable, "Only match this ability id (empty = any / tag-filtered)", null);
        this.getString(data, "Tag", this.tag, "", null,
            BuilderDescriptorState.Stable, "Match any ability carrying this tag (empty = id-filtered / any)", null);
        this.getString(data, "Phase", this.phase, "Any", null,
            BuilderDescriptorState.Stable, "Cast phase to match: Charging, Channeling, Active, or Any", null);
        this.getDouble(data, "Range", this.range, 24.0, null,
            BuilderDescriptorState.Stable, "Scan radius when no TargetSlot is given", null);
        this.getString(data, "TargetSlot", this.targetSlot, "", null,
            BuilderDescriptorState.Stable, "Only check the marked target in this slot (empty = scan nearby)", null);
        this.getBoolean(data, "IncludeSelf", this.includeSelf, false,
            BuilderDescriptorState.Stable, "Whether the NPC's own casts count when scanning nearby", null);
        this.getBoolean(data, "Self", this.self, false,
            BuilderDescriptorState.Stable, "Check the NPC ITSELF only — outranks TargetSlot and Range", null);
        return this;
    }

    @Nonnull
    @Override
    public Sensor build(@Nonnull BuilderSupport builderSupport) {
        return new SensorAbilityActivity(this, builderSupport);
    }

    public String getAbility(@Nonnull BuilderSupport s) { return this.ability.get(s.getExecutionContext()); }

    public String getTag(@Nonnull BuilderSupport s) { return this.tag.get(s.getExecutionContext()); }

    public String getPhase(@Nonnull BuilderSupport s) { return this.phase.get(s.getExecutionContext()); }

    public double getRange(@Nonnull BuilderSupport s) { return this.range.get(s.getExecutionContext()); }

    public boolean getSelf(@Nonnull BuilderSupport s) { return this.self.get(s.getExecutionContext()); }

    /** Resolved marked-target slot index, or {@code -1} when unset (scan nearby instead). */
    public int getTargetSlot(@Nonnull BuilderSupport s)
    {
        String name = this.targetSlot.get(s.getExecutionContext());
        return name == null || name.isEmpty() ? -1 : s.getTargetSlot(name);
    }

    public boolean getIncludeSelf(@Nonnull BuilderSupport s) { return this.includeSelf.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Matches when a nearby entity or the marked target is casting a matching ability";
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
