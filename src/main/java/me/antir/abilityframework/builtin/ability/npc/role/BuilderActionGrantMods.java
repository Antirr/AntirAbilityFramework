package me.antir.abilityframework.builtin.ability.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringArrayHolder;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase;
import com.hypixel.hytale.server.npc.instructions.Action;

import javax.annotation.Nonnull;

/**
 * Role action {@code GrantMods}: holds ability mods on this NPC, the way a talent holds them on a player.
 *
 * <pre>{@code
 * { "Type": "GrantMods", "Mods": [ "Air_Dash" ], "Once": true }
 * { "Type": "GrantMods", "Mods": [ "Air_Dash", "Empowered_Strikes:3" ], "Once": true }
 * }</pre>
 *
 * <ul>
 * <li>A move added by a mod's {@code Patch} does not exist until the mod is held, so
 *     {@code UnlockMoves} cannot reach it (it silently does nothing).</li>
 * <li>{@code "ModId:stacks"}; a bare id is one stack. Indefinite and unsaved (the role re-applies on
 *     spawn), under the {@code npc} source, so a regrant replaces.</li>
 * <li>Pair with {@code "Once": true}; the grant is idempotent either way.</li>
 * </ul>
 */
public class BuilderActionGrantMods extends BuilderActionBase
{
    protected final StringArrayHolder mods = new StringArrayHolder();

    @Nonnull
    @Override
    public Builder<Action> readConfig(@Nonnull JsonElement data)
    {
        this.getStringArray(data, "Mods", this.mods, new String[0], 0, Integer.MAX_VALUE, null,
            BuilderDescriptorState.Stable,
            "Mod ids, each optionally suffixed \":stacks\". Blank entries are ignored, so a variant can "
            + "spell \"no mods\" as one", null);
        return this;
    }

    @Nonnull
    @Override
    public Action build(@Nonnull BuilderSupport builderSupport) {
        return new ActionGrantMods(this, builderSupport);
    }

    public String[] getMods(@Nonnull BuilderSupport s) { return this.mods.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Holds ability mods on this NPC, the way a talent holds them on a player";
    }

    @Nonnull
    @Override
    public String getLongDescription() {
        return "Grants mod assets indefinitely under the role's own source, which is the only way to reach a move "
            + "that a mod's Patch adds rather than one the ability declares behind an Unlock gate";
    }

    @Nonnull
    @Override
    public BuilderDescriptorState getBuilderDescriptorState() {
        return BuilderDescriptorState.Stable;
    }
}
