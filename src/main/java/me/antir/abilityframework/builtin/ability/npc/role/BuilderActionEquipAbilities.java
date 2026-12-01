package me.antir.abilityframework.builtin.ability.npc.role;

import com.google.gson.JsonElement;
import com.hypixel.hytale.server.npc.asset.builder.Builder;
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.IntHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringArrayHolder;
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder;
import com.hypixel.hytale.server.npc.asset.builder.validators.StringNotEmptyValidator;
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase;
import com.hypixel.hytale.server.npc.instructions.Action;

import javax.annotation.Nonnull;

/**
 * Role action {@code EquipAbilities}: gives this NPC a loadout bar and fills it.
 *
 * <pre>{@code
 * { "Type": "EquipAbilities", "Bar": "Cards", "Capacity": 8,
 *   "Abilities": [ "Jab", "Hook", "Uppercut", "Heavy_Smash" ], "Active": true, "Once": true }
 * }</pre>
 *
 * <ul>
 * <li>A bar is needed for anything the loadout decides (stance-rewritten slots, combo stages).</li>
 * <li>{@code Active} focuses the bar (NPCs have no item or menu to do it); an unnamed slot press uses the
 *     focused bar.</li>
 * <li>Skips the player tag filter and duplicate rule. Pair with {@code GrantAbilities}: an unlearned
 *     slot resolves to nothing.</li>
 * </ul>
 */
public class BuilderActionEquipAbilities extends BuilderActionBase
{
    protected final StringHolder bar = new StringHolder();
    protected final StringArrayHolder abilities = new StringArrayHolder();
    protected final IntHolder capacity = new IntHolder();
    protected final IntHolder firstSlot = new IntHolder();
    protected final BooleanHolder active = new BooleanHolder();

    @Nonnull
    @Override
    public Builder<Action> readConfig(@Nonnull JsonElement data)
    {
        this.requireString(data, "Bar", this.bar, StringNotEmptyValidator.get(),
            BuilderDescriptorState.Stable, "The bar to fill, created if the NPC has none of that name", null);
        this.getStringArray(data, "Abilities", this.abilities, new String[0], 0, Integer.MAX_VALUE, null,
            BuilderDescriptorState.Stable,
            "Ability ids to slot, consecutively from FirstSlot. Blank entries are ignored", null);
        this.getInt(data, "Capacity", this.capacity, 0, null,
            BuilderDescriptorState.Stable,
            "Size to create the bar at; raised automatically to fit what is being slotted", null);
        this.getInt(data, "FirstSlot", this.firstSlot, 0, null,
            BuilderDescriptorState.Stable,
            "The slot the first entry lands in, so two nodes can fill one bar in halves", null);
        this.getBoolean(data, "Active", this.active, true,
            BuilderDescriptorState.Stable,
            "Focus this bar, so slot presses that name no bar address it", null);
        return this;
    }

    @Nonnull
    @Override
    public Action build(@Nonnull BuilderSupport builderSupport) {
        return new ActionEquipAbilities(this, builderSupport);
    }

    public String getBar(@Nonnull BuilderSupport s) { return this.bar.get(s.getExecutionContext()); }

    public String[] getAbilities(@Nonnull BuilderSupport s) { return this.abilities.get(s.getExecutionContext()); }

    public int getCapacity(@Nonnull BuilderSupport s) { return this.capacity.get(s.getExecutionContext()); }

    public int getFirstSlot(@Nonnull BuilderSupport s) { return this.firstSlot.get(s.getExecutionContext()); }

    public boolean getActive(@Nonnull BuilderSupport s) { return this.active.get(s.getExecutionContext()); }

    @Nonnull
    @Override
    public String getShortDescription() {
        return "Gives this NPC a loadout bar and slots abilities into it";
    }

    @Nonnull
    @Override
    public String getLongDescription() {
        return "Creates or fills a loadout bar so the NPC can press SLOTS rather than name abilities, which is what "
            + "makes stance swaps, talent-injected moves and combo stages reach it the same way they reach a player";
    }

    @Nonnull
    @Override
    public BuilderDescriptorState getBuilderDescriptorState() {
        return BuilderDescriptorState.Stable;
    }
}
