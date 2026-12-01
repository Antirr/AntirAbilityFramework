package me.antir.abilityframework.builtin.ability.commands;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutAsset;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutBar;
import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.ability.data.loadout.EquipResult;

import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.subject;
import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.tickOf;

import java.util.ArrayList;
import java.util.List;

/**
 * The loadout half of {@code /ability}: equip, unequip, list. {@code --bar} defaults to the focused
 * bar throughout.
 */
public final class LoadoutCommands
{
    private LoadoutCommands() {}

    // ======================== SHARED ========================
    /** Bar names from the authored layouts. Suggestion only; an equip resolves against the entity. */
    static SuggestArgType barNames()
    {
        return new SuggestArgType("bar", "<bar>", () ->
        {
            List<String> names = new ArrayList<>();
            for (LoadoutAsset layout : LoadoutAsset.all())
            {
                for (LoadoutAsset.BarDef bar : layout.bars())
                {
                    if (!names.contains(bar.name())) names.add(bar.name());
                }
            }
            return names;
        });
    }

    // ======================== EQUIP ========================
    /** {@code /ability equip <ability> [--bar=] [--slot=]} */
    public static class EquipCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id to equip", ArgTypes.STRING)
            .withSuggestionOverride(StorageCommands.abilityIds());
        private final OptionalArg<String> barArg = this.withOptionalArg("bar",
            "Bar to equip into; defaults to the focused bar", barNames());
        private final DefaultArg<Integer> slotArg = this.withDefaultArg("slot",
            "Slot within the bar; defaults to the first empty one", ArgTypes.INTEGER, -1, "first empty");
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to act on; defaults to you", ArgTypes.PLAYER_REF);

        public EquipCommand()
        {
            super("equip", "Equip a learned ability into a loadout bar slot");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            Ref<EntityStore> subject = subject(context, this.targetArg.get(context), ref);
            if (subject == null) return;

            String abilityId = this.abilityArg.get(context);
            String barName = this.barArg.get(context);
            Integer authored = this.slotArg.get(context);
            int slot = authored != null ? authored : -1;

            EquipResult result = AbilityApi.equip(subject.getStore(), subject, tickOf(subject),
                barName, slot, abilityId);
            if (!result.isOk())
            {
                context.sendMessage(Message.raw(result.describe(abilityId, barName)));
                return;
            }

            AbilityLoadoutComponent loadout = subject.getStore().getComponent(subject, AbilityLoadoutComponent.getComponentType());
            String[] where = loadout != null ? loadout.whereEquipped(abilityId) : new String[0];
            context.sendMessage(Message.raw("Equipped " + abilityId
                + (where.length > 0 ? " at " + String.join(", ", where) : "") + "."));
        }
    }

    // ======================== UNEQUIP ========================
    /**
     * {@code /ability unequip <ability|--bar= --slot=>}: an ability comes off every bar; a bar and
     * slot empties just that slot.
     */
    public static class UnequipCommand extends AbstractPlayerCommand
    {
        private final OptionalArg<String> abilityArg = this.withOptionalArg("ability",
            "Ability to take off every bar; omit and give --bar/--slot to empty one slot", StorageCommands.abilityIds());
        private final OptionalArg<String> barArg = this.withOptionalArg("bar",
            "Bar to empty a slot in; defaults to the focused bar", barNames());
        private final DefaultArg<Integer> slotArg = this.withDefaultArg("slot",
            "Slot to empty", ArgTypes.INTEGER, -1, "none");
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to act on; defaults to you", ArgTypes.PLAYER_REF);

        public UnequipCommand()
        {
            super("unequip", "Take an ability off every bar, or empty one bar slot");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            Ref<EntityStore> subject = subject(context, this.targetArg.get(context), ref);
            if (subject == null) return;

            String abilityId = this.abilityArg.get(context);
            String barName = this.barArg.get(context);
            Integer authored = this.slotArg.get(context);
            int slot = authored != null ? authored : -1;

            AbilityLoadoutComponent loadout = subject.getStore().getComponent(subject, AbilityLoadoutComponent.getComponentType());
            if (abilityId != null && !abilityId.isEmpty())
            {
                int removed = loadout != null ? loadout.unequipEverywhere(abilityId) : 0;
                context.sendMessage(Message.raw(removed > 0
                    ? "Unequipped " + abilityId + " from " + removed + (removed == 1 ? " slot." : " slots.")
                    : abilityId + " is not equipped anywhere."));
                return;
            }

            if (slot < 0)
            {
                context.sendMessage(Message.raw("Name an ability, or give --slot= (with --bar= for a bar other than the focused one)."));
                return;
            }

            String was = loadout != null ? loadout.unequip(barName, slot) : null;
            context.sendMessage(Message.raw(was != null
                ? "Unequipped " + was + "."
                : "That slot was already empty."));
        }
    }

    // ======================== LIST ========================
    /** {@code /ability loadout [--bar=]}: the bars, their filters, and what is in them. */
    public static class LoadoutListCommand extends AbstractPlayerCommand
    {
        private final OptionalArg<String> barArg = this.withOptionalArg("bar",
            "Show only this bar", barNames());
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to inspect; defaults to you", ArgTypes.PLAYER_REF);

        public LoadoutListCommand()
        {
            super("loadout", "Show the loadout bars and what is equipped in them");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            Ref<EntityStore> subject = subject(context, this.targetArg.get(context), ref);
            if (subject == null) return;

            AbilityLoadoutComponent loadout = subject.getStore().getComponent(subject, AbilityLoadoutComponent.getComponentType());
            if (loadout == null || !loadout.hasLayout())
            {
                context.sendMessage(Message.raw(LoadoutAsset.anyAuthored()
                    ? "No loadout installed yet — rejoin, or check the layout loaded."
                    : "No loadout layouts are authored. Add one at Server/Ability/Loadouts/<Id>.json."));
                return;
            }

            String only = this.barArg.get(context);
            context.sendMessage(Message.raw("Loadout (" + loadout.barCount() + " bars, focused: "
                + (loadout.activeBarName().isEmpty() ? "none" : loadout.activeBarName()) + "):"));

            for (LoadoutBar bar : loadout.bars())
            {
                if (only != null && !only.isEmpty() && !bar.name().equalsIgnoreCase(only)) continue;

                StringBuilder head = new StringBuilder("  ").append(bar.name())
                    .append("  ").append(bar.occupiedCount()).append('/').append(bar.capacity());
                if (bar.name().equalsIgnoreCase(loadout.activeBarName())) head.append("  [focused]");
                if (!bar.isCyclable()) head.append("  [no-cycle]");
                if (bar.allowsDuplicates()) head.append("  [duplicates]");
                head.append(bar.isOpen() ? "  (open)" : "  (" + String.join("|", bar.acceptedTags()) + ")");
                context.sendMessage(Message.raw(head.toString()));

                for (int slot = 0; slot < bar.capacity(); slot++)
                {
                    AbilityKey held = bar.slot(slot);
                    // The cursor shows on empty slots too.
                    String cursor = slot == bar.highlight() ? " <" : "";
                    context.sendMessage(Message.raw("    " + slot + ": "
                        + (held.isNone() ? "-" : held.name()) + cursor));
                }
            }
        }
    }
}
