package me.antir.abilityframework.builtin.stance.command;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractTargetEntityCommand;
import com.hypixel.hytale.server.core.modules.interaction.Interactions;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.stance.api.StanceApi;
import me.antir.abilityframework.builtin.stance.component.InteractionStance;
import me.antir.abilityframework.builtin.stance.data.StanceRegistry;
import me.antir.abilityframework.builtin.stance.data.Stance;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code /stance}: which stance somebody is in, what it is doing to their keys, and putting them in
 * another one by hand.
 *
 * <pre>
 * /stance                    what this entity is in, and every key it currently owns
 * /stance --set=Technique    put them in one
 * /stance --set=             take them out of every stance
 * /stance --cycle            step to the stance this one names as its Next
 * /stance --list             every stance the server has loaded
 * /stance cycle              step YOURSELF to your stance's Next; open to every player
 * </pre>
 *
 * <p>{@code /stance} itself targets any entity and is op-only. {@code /stance cycle} is the player's
 * own way round the ring, for a pack that puts no stance key on any input.
 *
 * <h2>Why the readout shows the LIVE override map</h2>
 * Because "which stance am I in" is not the question anybody debugging this actually has. The
 * failures worth catching are all one step further on: a key the stance claims but has yielded to
 * the item in hand, a row some other system installed, a stance whose bars were not installed when
 * it was entered. So the report prints what the engine's {@code Interactions} component holds right
 * now beside what the stance asked for, and marks the difference.
 */
public final class StanceCommands
{
    private StanceCommands() {}

    /**
     * {@code /stance cycle}: the sender steps to the stance theirs names as its {@code Next}.
     *
     * <p>Open to everyone because it can only ever move the sender, along a ring the content
     * authored, which is exactly what a {@code SetStance} cycle press does from a key.
     */
    public static final class CycleCommand extends AbstractPlayerCommand
    {
        public CycleCommand()
        {
            super("cycle", "Step to the next stance in the ring");
            this.requireNoPermission();
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            String before = StanceApi.current(store, ref);
            String landed = StanceApi.cycle(store, ref, null);
            if (landed.isEmpty() || landed.equals(before))
            {
                context.sendMessage(Message.raw(before.isEmpty()
                    ? "You are in no stance, so there is no ring to cycle."
                    : "'" + before + "' names no Next stance."));
                return;
            }

            Stance stance = StanceRegistry.of(landed);
            context.sendMessage(Message.raw("Stance: " + (stance != null ? stance.display() : landed)));
        }
    }

    /** Reads and writes an entity's stance. */
    public static final class StanceCommand extends AbstractTargetEntityCommand
    {
        private final OptionalArg<String> setArg = this.withOptionalArg("set",
            "Stance to enter; empty takes them out of every stance", ArgTypes.STRING);
        private final OptionalArg<Boolean> cycleArg = this.withOptionalArg("cycle",
            "Step to the stance the current one names as its Next", ArgTypes.BOOLEAN);
        private final OptionalArg<Boolean> listArg = this.withOptionalArg("list",
            "List every loaded stance instead of reading an entity", ArgTypes.BOOLEAN);

        public StanceCommand()
        {
            super("stance", "Show or set an entity's interaction stance");
            this.addSubCommand(new CycleCommand());
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            if (Boolean.TRUE.equals(this.listArg.get(context)))
            {
                list(context);
                return;
            }

            String set = this.setArg.get(context);
            boolean cycle = Boolean.TRUE.equals(this.cycleArg.get(context));

            for (Ref<EntityStore> target : entities)
            {
                if (target == null || !target.isValid()) continue;

                if (set != null || cycle) write(context, store, target, set, cycle);
                report(context, store, target);
            }
        }

        private static void list(CommandContext context)
        {
            List<String> ids = new ArrayList<>(StanceRegistry.ids());
            if (ids.isEmpty())
            {
                context.sendMessage(Message.raw("No stances are loaded."));
                return;
            }

            ids.sort(String::compareTo);
            context.sendMessage(Message.raw("Stances (" + ids.size() + "):"));
            for (String id : ids)
            {
                Stance stance = StanceRegistry.of(id);
                if (stance == null) continue;

                StringBuilder line = new StringBuilder("  ").append(id)
                    .append(" [").append(Integer.bitCount(stance.claimedMask())).append(" keys, yield ")
                    .append(stance.yield().name().toLowerCase()).append(']');
                if (stance.next() != null) line.append(" -> ").append(stance.next());
                context.sendMessage(Message.raw(line.toString()));
            }
        }

        /**
         * Writes the stance straight to the store rather than through a command buffer.
         *
         * <p>A command runs on the world thread outside a system tick, so this is visible to the
         * report below rather than a tick later. What it does NOT do is install anything: the
         * reconcile picks the change up on its next tick, exactly as it would for a key press, which
         * is what makes the command a real test of the path rather than a second implementation of
         * it.
         */
        private static void write(CommandContext context, Store<EntityStore> store, Ref<EntityStore> target,
                                  String set, boolean cycle)
        {
            InteractionStance state = store.ensureAndGetComponent(target, InteractionStance.getComponentType());
            if (state == null)
            {
                context.sendMessage(Message.raw("Could not attach a stance component to that entity."));
                return;
            }

            String wanted;
            if (cycle)
            {
                Stance current = state.resolved();
                wanted = current != null && current.next() != null ? current.next() : set;
                if (wanted == null)
                {
                    context.sendMessage(Message.raw("Nothing to cycle to: "
                        + (current != null ? "'" + current.id() + "' names no Next" : "no stance is in force")));
                    return;
                }
            }
            else wanted = set;

            if (wanted != null && !wanted.isEmpty() && StanceRegistry.of(wanted) == null)
            {
                context.sendMessage(Message.raw("No stance called '" + wanted + "'. Try --list."));
                return;
            }

            state.setStance(wanted);
            // The stamp is what the reconcile skips on, and it is keyed off the stance name, so this
            // would be picked up anyway. Invalidated all the same because a command is also how
            // somebody re-asserts a stance they suspect has drifted, and "set it to what it already
            // is" should then actually do something.
            state.invalidate();
        }

        private static void report(CommandContext context, Store<EntityStore> store, Ref<EntityStore> target)
        {
            InteractionStance state = InteractionStance.of(store, target);
            if (state == null || state.stance().isEmpty())
            {
                context.sendMessage(Message.raw("In no stance."));
                return;
            }

            Stance stance = state.resolved();
            if (stance == null)
            {
                context.sendMessage(Message.raw("In '" + state.stance()
                    + "', which no loaded stance declares. Its keys are not installed."));
                return;
            }

            context.sendMessage(Message.raw("Stance: " + stance.id() + " (" + stance.display() + ")"
                + ", yield " + stance.yield().name().toLowerCase()
                + (stance.next() != null ? ", next " + stance.next() : "")));

            if (stance.movesFocus())
            {
                context.sendMessage(Message.raw("  bars: " + String.join(", ", stance.bars())
                    + (state.previousBar().isEmpty() ? "" : "  (came from " + state.previousBar() + ")")));
            }

            // The live map beside what was asked for. A key the stance claims but that is not
            // installed has been yielded to the hand, which is the answer to most of the questions
            // this command gets asked.
            Interactions live = store.getComponent(target, Interactions.getComponentType());
            Map<InteractionType, String> rows = live != null ? live.getInteractions() : Map.of();

            for (InteractionType type : InteractionType.VALUES)
            {
                boolean claimed = stance.claims(type);
                String installed = rows.get(type);
                if (!claimed && installed == null) continue;

                String note;
                if (!claimed) note = "  " + type.name() + ": " + installed + "  (not this stance's)";
                else if (installed == null) note = "  " + type.name() + ": yielded to the held item";
                else note = "  " + type.name() + ": " + installed;

                context.sendMessage(Message.raw(note));
            }
        }
    }
}
