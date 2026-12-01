package me.antir.abilityframework.builtin.radial.command;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.radial.RadialModule;
import me.antir.abilityframework.builtin.radial.RadialRegistry;
import me.antir.abilityframework.builtin.radial.component.RadialLayout;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code /radial show|move|reset} — the player's saved slice arrangement for a radial, held in
 * {@link RadialLayout}.
 *
 * <p>Ordering lives on a command rather than in the wheel because a wheel is a HOLD: dragging a
 * slice around a radial the player is holding a key to keep open needs input the custom-UI layer
 * doesn't offer for arbitrary elements. The storage is per-player and persists, so an arrangement
 * set once here survives relogs and applies every time that radial opens.
 *
 * <p>Positions are 1-based on the command surface and 0-based inside. A saved order is a
 * preference, never a filter — an entry that appeared after the arrangement was saved still shows
 * up, at the end, where it can then be moved.
 *
 * <h2>Suggestions are live</h2>
 * The ids offered to tab-completion come from {@link RadialRegistry} at SUGGEST time, not at
 * registration. Commands are constructed during command registration, which runs before a consuming
 * mod has registered its radials, so a list captured then would only ever contain the framework's
 * own. Radials opened directly rather than by name — a selector, an ability's states — aren't in the
 * registry at all and are still typed by hand.
 */
public class RadialCommand extends AbstractCommandCollection
{
    public RadialCommand()
    {
        super("radial", "Show or rearrange the slices on a radial");
        this.addSubCommand(new ShowCommand());
        this.addSubCommand(new MoveCommand());
        this.addSubCommand(new ResetCommand());
    }

    // Fetched live rather than cached in a static final: these commands are constructed during
    // command registration, which runs BEFORE the component registry, so a load-time capture would
    // bind null and every getComponent would NPE.
    @Nonnull
    private static ComponentType<EntityStore, RadialLayout> layoutType() {
        return RadialModule.layoutType();
    }

    /** Every registered radial, under the id its arrangement is actually filed against. */
    @Nonnull
    private static SuggestArgType radialIds()
    {
        return new SuggestArgType("radial", "<radial id>", () -> {
            List<String> out = new ArrayList<>();
            for (String id : RadialRegistry.ids()) out.add(RadialRegistry.layoutId(id));
            return out;
        });
    }

    /** Ensures the component exists before a write — a player who has never arranged one has none. */
    @Nonnull
    private static RadialLayout ensure(Store<EntityStore> store, Ref<EntityStore> ref)
    {
        RadialLayout layout = store.getComponent(ref, layoutType());
        if (layout != null) return layout;

        RadialLayout created = new RadialLayout();
        store.putComponent(ref, layoutType(), created);
        return created;
    }

    /** {@code /radial show <radial>} — the saved sequence, or nothing if natural order. */
    public static class ShowCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> radialArg = this.withRequiredArg("radial", "Radial id", ArgTypes.STRING)
            .withSuggestionOverride(radialIds());

        public ShowCommand() {
            super("show", "Show the saved slice order for a radial");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String radial = radialArg.get(context);
            RadialLayout layout = store.getComponent(ref, layoutType());
            List<String> order = layout != null ? layout.order(radial) : List.of();
            if (order.isEmpty())
            {
                context.sendMessage(Message.raw(radial + ": no saved order (slices appear in their natural order)"));
                return;
            }

            StringBuilder out = new StringBuilder(radial + ":");
            for (int i = 0; i < order.size(); i++) out.append("\n  ").append(i + 1).append(". ").append(order.get(i));
            context.sendMessage(Message.raw(out.toString()));
        }
    }

    /** {@code /radial move <radial> <key> <position>} — 1-based target position. */
    public static class MoveCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> radialArg = this.withRequiredArg("radial", "Radial id", ArgTypes.STRING)
            .withSuggestionOverride(radialIds());
        private final RequiredArg<String> keyArg = this.withRequiredArg("key", "Slice key (whatever the radial's nodes use as an order key)", ArgTypes.STRING);
        private final RequiredArg<Integer> positionArg = this.withRequiredArg("position", "Target position, 1-based", ArgTypes.INTEGER);

        public MoveCommand() {
            super("move", "Move one slice to a position on a radial");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String radial = radialArg.get(context);
            String key = keyArg.get(context);
            int position = Math.max(1, positionArg.get(context));

            RadialLayout layout = ensure(store, ref);
            // Seeded from what is already saved: the command has no view of the radial's live
            // contents, so a key that has never been arranged simply lands at the position asked
            // for and the rest of the slices fall in behind it.
            List<String> current = new ArrayList<>(layout.order(radial));
            layout.move(radial, current, key, position - 1);

            List<String> updated = layout.order(radial);
            int landed = updated.indexOf(key);
            context.sendMessage(Message.raw(radial + ": " + key + " is now #"
                + (landed >= 0 ? landed + 1 : position) + " of " + updated.size()));
        }
    }

    /** {@code /radial reset <radial>} — back to natural order. */
    public static class ResetCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> radialArg = this.withRequiredArg("radial", "Radial id", ArgTypes.STRING)
            .withSuggestionOverride(radialIds());

        public ResetCommand() {
            super("reset", "Forget the saved slice order for a radial");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String radial = radialArg.get(context);
            RadialLayout layout = store.getComponent(ref, layoutType());
            boolean cleared = layout != null && layout.clear(radial);
            context.sendMessage(Message.raw(cleared
                ? radial + ": order cleared — slices return to their natural order"
                : radial + ": nothing saved to clear"));
        }
    }
}
