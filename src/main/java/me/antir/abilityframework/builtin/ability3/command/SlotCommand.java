package me.antir.abilityframework.builtin.ability3.command;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.data.LoadoutBar;

import javax.annotation.Nonnull;

/**
 * /aaf slot set|clear|select|bar|list — manages the {@link AbilityLoadout} bars driven
 * by the Ability Focus item. clear/select work on the ACTIVE bar (switch with {@code
 * bar}); set takes an optional trailing bar number and defaults to the active one. {@code
 * list} with no argument is the all-loadouts overview ({@code #: Name (used/cap)}), and
 * {@code list <bar>} details one loadout's slots. Slots and bars are 1-based on the
 * command surface, 0-based inside. Slotting requires the ability to be learned and to pass
 * the bar's tag filter.
 */
public class SlotCommand extends AbstractCommandCollection
{
    // Fetch the component types LIVE rather than caching them in static finals: these commands are
    // constructed during the plugin's command-registration phase, which runs BEFORE registerEntityRegistry,
    // so a static-final capture at class-load time would bind null and every getComponent would NPE.
    // AbilitiesModule's accessors return the live registered types once setup has progressed past registration.
    @Nonnull
    private static ComponentType<EntityStore, AbilityLoadout> loadoutType() {
        return AbilitiesModule.abilityLoadoutType();
    }

    public SlotCommand()
    {
        super("slot", "Manage the ability loadout slots");
        this.addSubCommand(new SetCommand());
        this.addSubCommand(new ClearCommand());
        this.addSubCommand(new SelectCommand());
        this.addSubCommand(new BarCommand());
        this.addSubCommand(new ListCommand());
    }

    static SuggestArgType slotNumbers() {
        return SuggestArgType.of("slot", "<1-" + AbilityLoadout.DEFAULT_SLOT_COUNT + ">", "1", "2", "3", "4", "5");
    }

    /** 1-based command slot -> 0-based bar slot, or -1 with feedback when out of range. */
    static int slotIndex(CommandContext context, int oneBased, LoadoutBar bar)
    {
        if (oneBased < 1 || oneBased > bar.capacity()) {
            context.sendMessage(Message.raw("Slot must be 1-" + bar.capacity()
                + (bar.name().isEmpty() ? "" : " (" + bar.name() + ")")));
            return -1;
        }
        return oneBased - 1;
    }

    static String describeFilter(LoadoutBar bar) {
        return bar.isOpen() ? "any" : String.join(", ", bar.acceptedTags());
    }

    /** 1-based bar arg (0 = active) -> 0-based bar index, or -1 with feedback when out of range. */
    static int barIndex(CommandContext context, AbilityLoadout loadout, int oneBased)
    {
        if (oneBased <= 0) return loadout.activeBarIndex();
        if (oneBased > loadout.barCount()) {
            context.sendMessage(Message.raw("Bar must be 1-" + loadout.barCount()));
            return -1;
        }
        return oneBased - 1;
    }

    /** Detailed slot line for one bar: {@code > 1: Name (accepts: x): 1:ability, [2:other], ...}. */
    static void sendBarDetail(CommandContext context, AbilityLoadout loadout,
                              Store<EntityStore> store, Ref<EntityStore> ref, int barIndex)
    {
        LoadoutBar bar = loadout.bar(barIndex);
        boolean active = barIndex == loadout.activeBarIndex();
        StringBuilder sb = new StringBuilder(active ? "> " : "  ");
        sb.append(barIndex + 1).append(": ").append(bar.name())
            .append(" (accepts: ").append(describeFilter(bar)).append("): ");
        for (int s = 0; s < bar.capacity(); s++)
        {
            if (s > 0) sb.append(", ");
            int bookSlot = bar.slot(s);
            String id = bookSlot >= 0 ? AbilityBooks.abilityId(store, ref, bookSlot) : null;
            String ability = id != null ? id : "-";
            boolean highlighted = active && s == loadout.highlight();
            if (highlighted) sb.append('[');
            sb.append(s + 1).append(':').append(ability);
            if (highlighted) sb.append(']');
        }
        context.sendMessage(Message.raw(sb.toString()));
    }

    public static class SetCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<Integer> slotArg = this.withRequiredArg("slot", "Slot number", ArgTypes.INTEGER)
            .withSuggestionOverride(slotNumbers());
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(AbilityCommand.abilityIds());
        private final DefaultArg<Integer> barArg =
            this.withDefaultArg("bar", "Loadout/bar number (default: active)", ArgTypes.INTEGER, 0, "active");

        public SetCommand()
        {
            super("set", "Put a learned ability into a slot of a bar (defaults to the active bar)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            String abilityId = abilityArg.get(context);
            int bookSlot = AbilityBooks.slotOf(store, ref, abilityId);
            if (bookSlot < 0) {
                context.sendMessage(Message.raw("Not learned: " + abilityId + " — /aaf learn it first"));
                return;
            }
            AbilityLoadout loadout = store.ensureAndGetComponent(ref, loadoutType());
            loadout.migrateLegacy(store, ref);
            int barIdx = barIndex(context, loadout, barArg.get(context));
            if (barIdx < 0) return;
            LoadoutBar bar = loadout.bar(barIdx);
            int slot = slotIndex(context, slotArg.get(context), bar);
            if (slot < 0) return;
            switch (loadout.trySlot(store, ref, barIdx, slot, bookSlot)) {
                case OK -> context.sendMessage(Message.raw(bar.name() + " slot " + (slot + 1) + " = " + abilityId));
                case NOT_ACCEPTED -> context.sendMessage(Message.raw(abilityId + " doesn't fit " + bar.name()
                    + " (accepts: " + describeFilter(bar) + ") — tag it via Tags"));
                case LOCKED -> context.sendMessage(Message.raw(abilityId + " is locked — unlock it first"));
                case DUPLICATE -> context.sendMessage(Message.raw(bar.name() + " already holds " + abilityId));
                default -> context.sendMessage(Message.raw("Couldn't slot " + abilityId));
            }
        }
    }

    public static class ClearCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<Integer> slotArg = this.withRequiredArg("slot", "Slot number", ArgTypes.INTEGER)
            .withSuggestionOverride(slotNumbers());

        public ClearCommand()
        {
            super("clear", "Empty a slot of the active bar");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            AbilityLoadout loadout = store.getComponent(ref, loadoutType());
            if (loadout == null) {
                context.sendMessage(Message.raw("Loadout: (empty)"));
                return;
            }
            loadout.migrateLegacy(store, ref);
            int slot = slotIndex(context, slotArg.get(context), loadout.activeBar());
            if (slot < 0) return;
            loadout.clearSlot(loadout.activeBarIndex(), slot);
            context.sendMessage(Message.raw("Slot " + (slot + 1) + " cleared"));
        }
    }

    public static class SelectCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<Integer> slotArg = this.withRequiredArg("slot", "Slot number", ArgTypes.INTEGER)
            .withSuggestionOverride(slotNumbers());

        public SelectCommand()
        {
            super("select", "Make a slot of the active bar the selected one");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            AbilityLoadout loadout = store.ensureAndGetComponent(ref, loadoutType());
            loadout.migrateLegacy(store, ref);
            int slot = slotIndex(context, slotArg.get(context), loadout.activeBar());
            if (slot < 0) return;
            loadout.setHighlight(slot);
            String ability = loadout.selectedAbilityId(store, ref);
            context.sendMessage(Message.raw("Selected slot " + (slot + 1)
                + (ability.isEmpty() ? " (empty)" : " — " + ability)));
        }
    }

    public static class BarCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<Integer> barArg = this.withRequiredArg("bar", "Bar number", ArgTypes.INTEGER);

        public BarCommand()
        {
            super("bar", "Switch the active loadout bar");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            AbilityLoadout loadout = store.ensureAndGetComponent(ref, loadoutType());
            int oneBased = barArg.get(context);
            if (oneBased < 1 || oneBased > loadout.barCount()) {
                context.sendMessage(Message.raw("Bar must be 1-" + loadout.barCount()));
                return;
            }
            loadout.setActiveBar(oneBased - 1);
            LoadoutBar bar = loadout.activeBar();
            context.sendMessage(Message.raw("Active bar: " + bar.name()
                + " (accepts: " + describeFilter(bar) + ")"));
        }
    }

    public static class ListCommand extends AbstractPlayerCommand
    {
        private final DefaultArg<Integer> barArg =
            this.withDefaultArg("bar", "Loadout/bar to detail; omit for the all-loadouts overview", ArgTypes.INTEGER, 0, "all");

        public ListCommand()
        {
            super("list", "Overview of all loadouts, or the slots of one (/aaf slot list <bar>)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            AbilityLoadout loadout = store.getComponent(ref, loadoutType());
            if (loadout == null)
            {
                context.sendMessage(Message.raw("Loadout: (empty) — /aaf slot set <slot> <ability>"));
                return;
            }
            loadout.migrateLegacy(store, ref);

            int requested = barArg.get(context);
            if (requested <= 0)
            {
                // Overview: one compact line per loadout — "> #: Name (used/cap)", active marked.
                context.sendMessage(Message.raw("Loadouts (" + loadout.barCount() + "):"));
                for (int b = 0; b < loadout.barCount(); b++)
                {
                    LoadoutBar bar = loadout.bar(b);
                    context.sendMessage(Message.raw((b == loadout.activeBarIndex() ? "> " : "  ")
                        + (b + 1) + ": " + bar.name() + " (" + bar.occupiedCount() + "/" + bar.capacity() + ")"));
                }
                return;
            }

            // Detail one loadout's slots.
            int barIdx = barIndex(context, loadout, requested);
            if (barIdx < 0) return;
            sendBarDetail(context, loadout, store, ref, barIdx);
        }
    }
}
