package me.antir.abilityframework.builtin.ability3.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.IntHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringArrayHolder;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase;
import com.hypixel.hytale.server.npc.instructions.Action;

import javax.annotation.Nonnull;

/**
 * Role action {@code GrantAbilities}: learns framework abilities into the NPC's
 * slot table (created on first learn — the same components players use). Idempotent, but
 * pair with {@code "Once": true} in the tree so it runs a single time.
 *
 * <pre>{@code
 * { "Type": "GrantAbilities", "Abilities": ["npc_bolt", "npc_slam"], "Level": 2, "Once": true }
 * }</pre>
 */
public class BuilderActionGrantAbilities extends BuilderActionBase
{
    protected final StringArrayHolder abilities = new StringArrayHolder();
    protected final IntHolder level = new IntHolder();

    @Nonnull
    @Override
    public Builder<Action> readConfig(@Nonnull JsonElement data)
    {
        this.getStringArray(data, "Abilities", this.abilities, new String[0], 0, Integer.MAX_VALUE, null,
            BuilderDescriptorState.Stable, "The framework ability ids to learn", null);
        this.getInt(data, "Level", this.level, 1, null,
            BuilderDescriptorState.Stable, "Book level the abilities are learned at", null);
        return this;
    }

    @Nonnull
    @Override
    public Action build(@Nonnull BuilderSupport builderSupport) {
        return new ActionGrantAbilities(this, builderSupport);
    }

    public String[] getAbilities(@Nonnull BuilderSupport s) { return this.abilities.get(s.getExecutionContext()); }

    public int getLevel(@Nonnull BuilderSupport s) { return this.level.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Learns framework abilities into the NPC's learned abilities";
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
