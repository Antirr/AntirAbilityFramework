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
 * Role action {@code UnlockMoves}: opens named gated moves of abilities this NPC knows.
 *
 * <pre>{@code
 * { "Type": "UnlockMoves", "Moves": [ "Combat_Dash/AirDash" ], "Once": true }
 * }</pre>
 *
 * <p>Opens only the named moves behind {@code Unlock} blocks, for a move only one role should have
 * ({@code GrantAbilities} waives every gate). Entries are {@code "AbilityId/MoveName"}; always drained
 * after grants, since the bit lives on the library row.
 */
public class BuilderActionUnlockMoves extends BuilderActionBase
{
    protected final StringArrayHolder moves = new StringArrayHolder();

    @Nonnull
    @Override
    public Builder<Action> readConfig(@Nonnull JsonElement data)
    {
        this.getStringArray(data, "Moves", this.moves, new String[0], 0, Integer.MAX_VALUE, null,
            BuilderDescriptorState.Stable,
            "Gated moves to open, spelled \"AbilityId/MoveName\". Blank entries are ignored, so a variant can "
            + "spell \"no extra moves\" as one", null);
        return this;
    }

    @Nonnull
    @Override
    public Action build(@Nonnull BuilderSupport builderSupport) {
        return new ActionUnlockMoves(this, builderSupport);
    }

    public String[] getMoves(@Nonnull BuilderSupport s) { return this.moves.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Opens named gated moves of abilities this NPC knows";
    }

    @Nonnull
    @Override
    public String getLongDescription() {
        return "Opens exactly the gated moves named, leaving the rest gated — the per-role half of what GrantAbilities "
            + "does wholesale";
    }

    @Nonnull
    @Override
    public BuilderDescriptorState getBuilderDescriptorState() {
        return BuilderDescriptorState.Stable;
    }
}
