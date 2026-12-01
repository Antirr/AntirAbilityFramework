package me.antir.abilityframework.builtin.ability.npc.role;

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
 * Role action {@code GrantAbilities}: teaches this NPC a kit.
 *
 * <pre>{@code
 * { "Type": "GrantAbilities", "Abilities": [ "Jab", "Hook", "Uppercut" ], "Level": 6, "Once": true }
 * { "Type": "GrantAbilities",
 *   "Abilities": [ "Jab", "Hook", "Reverse_Technique:8", "Blade_Shrine:10" ],
 *   "Level": 6, "Once": true }
 * }</pre>
 *
 * <ul>
 * <li>{@code "AbilityId:level"} overrides {@code Level}. A string suffix, not objects, because only a
 *     string array can be overridden by a role variant's {@code Modify} block.</li>
 * <li>Unlock gates are waived (NPCs cannot satisfy player progression).</li>
 * <li>Pair with {@code "Once": true}; the learn is idempotent either way.</li>
 * </ul>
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
            BuilderDescriptorState.Stable,
            "Ability ids, each optionally suffixed \":level\". A bare id is learned at Level. "
            + "Blank entries are ignored, so a variant can spell \"no extra abilities\" as one", null);
        this.getInt(data, "Level", this.level, 1, null,
            BuilderDescriptorState.Stable,
            "The level entries with no \":level\" suffix are learned at", null);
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
        return "Teaches this NPC a kit of abilities, each at its own level";
    }

    @Nonnull
    @Override
    public String getLongDescription() {
        return "Learns abilities into the NPC's library with their unlock gates waived, since those gates are player "
            + "progression an NPC cannot satisfy";
    }

    @Nonnull
    @Override
    public BuilderDescriptorState getBuilderDescriptorState() {
        return BuilderDescriptorState.Stable;
    }
}
