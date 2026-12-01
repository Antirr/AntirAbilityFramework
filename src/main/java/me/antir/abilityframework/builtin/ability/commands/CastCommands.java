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
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntent;

import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.subject;
import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.describe;
import static me.antir.abilityframework.builtin.ability.commands.CommandTargets.tickOf;

import java.util.ArrayList;
import java.util.List;

/**
 * The cast half of {@code /ability}: press an ability without binding it.
 *
 * <p>A command has no command buffer and no tick of its own, and a queued press cannot be released.
 * So casts go through {@link NpcCastIntent}, the press session (press, hold, release) that any
 * entity can carry; a command hold then behaves exactly like a button hold.
 */
public final class CastCommands
{
    private CastCommands() {}

    // ======================== SHARED ========================
    /** Every move name any compiled ability declares. Suggestion only; the cast validates. */
    static SuggestArgType moveNames()
    {
        return new SuggestArgType("move", "<move>", () ->
        {
            List<String> names = new ArrayList<>();
            for (String abilityId : ProgramRegistry.ids())
            {
                ProgramRegistry.Compiled compiled = ProgramRegistry.of(abilityId);
                if (compiled == null) continue;

                for (String move : compiled.moveNames())
                {
                    // Index 0 is the top-level Execute, which has no name to press by.
                    if (!move.isEmpty() && !names.contains(move)) names.add(move);
                }
            }
            return names;
        });
    }

    /** The buttons content has bound something to. */
    static SuggestArgType inputNames()
    {
        return new SuggestArgType("input", "<input>", CastCommands::inputs);
    }

    private static List<String> inputs()
    {
        List<String> names = new ArrayList<>();
        for (int id = 1; id < Inputs.count(); id++)
        {
            String name = Inputs.name(id);
            if (!name.isEmpty()) names.add(name);
        }
        return names;
    }

    /**
     * The caster's press session, attached if missing. Through {@link PendingAttach} because a second
     * attach of the same component in one tick crashes.
     */
    private static NpcCastIntent intentOf(Ref<EntityStore> subject, long tick)
    {
        return PendingAttach.attach(subject.getStore(), subject,
            NpcCastIntent.getComponentType(), NpcCastIntent::new, tick);
    }

    // ======================== CAST ========================
    /**
     * {@code /ability cast <ability> [--move=] [--input=] [--state=] [--hold=] [--at=] [--forced=]}
     *
     * <p>The press is made next tick and faces the same gates, costs and cooldowns as a button.
     * {@code --move} names a move outright, {@code --input} lets the bind table pick, and
     * {@code --state} arms a stance first; they compose.
     */
    public static class CastCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability",
            "Ability id to cast", ArgTypes.STRING).withSuggestionOverride(StorageCommands.abilityIds());
        private final OptionalArg<String> moveArg = this.withOptionalArg("move",
            "Cast this move by name, bypassing the bind table", moveNames());
        private final OptionalArg<String> inputArg = this.withOptionalArg("input",
            "Press as this button, so the ability's binds pick the move", inputNames());
        private final OptionalArg<String> stateArg = this.withOptionalArg("state",
            "Arm this stance on the ability before pressing", ArgTypes.STRING);
        private final DefaultArg<Float> holdArg = this.withDefaultArg("hold",
            "Seconds to hold the input before letting go; negative holds until /ability release",
            ArgTypes.FLOAT, 0.0f, "0 (a tap)");
        private final OptionalArg<PlayerRef> atArg = this.withOptionalArg("at",
            "Seed this player as the cast's target, and face them for its whole duration", ArgTypes.PLAYER_REF);
        private final DefaultArg<Boolean> forcedArg = this.withDefaultArg("forced",
            "Cast it whether or not the caster has learned it; false requires a learned, enabled row",
            ArgTypes.BOOLEAN, true, "true");
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to cast AS; defaults to you", ArgTypes.PLAYER_REF);

        public CastCommand()
        {
            super("cast", "Cast an ability without equipping it, optionally naming a move, button, stance or hold");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            PlayerRef targetPlayer = this.targetArg.get(context);
            Ref<EntityStore> subject = subject(context, targetPlayer, ref);
            if (subject == null) return;

            String abilityId = this.abilityArg.get(context);
            // The subject's copy, so moves added by their mods validate.
            ProgramRegistry.Compiled compiled = AbilityPrograms.of(subject.getStore(), subject, abilityId);
            if (compiled == null)
            {
                context.sendMessage(Message.raw("No compiled ability '" + abilityId
                    + "'. Check /ability storage, or reload the pack it lives in."));
                return;
            }

            String move = this.moveArg.get(context);
            if (move != null && !move.isEmpty() && compiled.indexOf(move) < 0)
            {
                context.sendMessage(Message.raw(abilityId + " declares no move '" + move + "'. It has: "
                    + moves(compiled) + "."));
                return;
            }

            String inputName = this.inputArg.get(context);
            int input = Inputs.indexOf(inputName);
            if (inputName != null && !inputName.isEmpty() && input == Inputs.NONE)
            {
                // indexOf, not intern: a typo must not intern a new id or fall through to the unbound move.
                List<String> known = inputs();
                context.sendMessage(Message.raw("'" + inputName + "' is not a button anything binds."
                    + (known.isEmpty() ? "" : " Known: " + String.join(", ", known) + ".")));
                return;
            }

            String state = this.stateArg.get(context);
            AbilityStates states = compiled.states();
            if (state != null && !state.isEmpty() && states.indexOf(state) == AbilityStates.UNKNOWN)
            {
                context.sendMessage(Message.raw(abilityId + " declares no stance '" + state + "'"
                    + (states.isDeclared() ? ". It has: " + stances(states) + "." : " — it has no States block.")));
                return;
            }

            Float authoredHold = this.holdArg.get(context);
            float hold = authoredHold != null ? authoredHold : 0.0f;
            PlayerRef at = this.atArg.get(context);
            Ref<EntityStore> seeded = at != null ? at.getReference() : null;
            boolean forced = !Boolean.FALSE.equals(this.forcedArg.get(context));

            long tick = tickOf(subject);
            NpcCastIntent intent = intentOf(subject, tick);
            // begin resets the whole session, so everything the press carries is set after it.
            intent.begin(hold > 0.0f ? NpcCastIntent.MODE_TIMED
                : hold < 0.0f ? NpcCastIntent.MODE_HOLD : NpcCastIntent.MODE_TAP,
                abilityId, Math.max(0.0f, hold), 0.0f, forced, false);
            intent.move = move != null ? move : "";
            intent.input = input;
            intent.state = state != null ? state : "";
            if (seeded != null && seeded.isValid()) intent.targetRef = seeded;

            context.sendMessage(Message.raw(describe(targetPlayer) + " casting " + abilityId
                + (move != null && !move.isEmpty() ? "/" + move : "")
                + (state != null && !state.isEmpty() ? " in " + state : "")
                + (input != Inputs.NONE ? " as " + Inputs.name(input) : "")
                + (at != null ? " at " + at.getUsername() : "")
                + describeHold(hold) + "."));
        }

        private static String describeHold(float hold)
        {
            if (hold > 0.0f) return ", holding " + hold + "s";
            if (hold < 0.0f) return ", holding until /ability release";
            return "";
        }

        private static String moves(ProgramRegistry.Compiled compiled)
        {
            List<String> names = new ArrayList<>();
            for (String name : compiled.moveNames())
            {
                if (!name.isEmpty()) names.add(name);
            }
            return names.isEmpty() ? "only its top-level Execute" : String.join(", ", names);
        }

        private static String stances(AbilityStates states)
        {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < states.count(); i++)
            {
                String name = states.name(i);
                if (!name.isEmpty()) names.add(name);
            }
            return String.join(", ", names);
        }
    }

    // ======================== RELEASE ========================
    /**
     * {@code /ability release [--cancel] [--target=]}: lets go of a hold {@code /ability cast}
     * started. A release fires a charge with what it built; {@code --cancel} aborts it. Real button
     * holds are not reachable.
     */
    public static class ReleaseCommand extends AbstractPlayerCommand
    {
        private final DefaultArg<Boolean> cancelArg = this.withDefaultArg("cancel",
            "Abandon the press instead of letting go, so a charge aborts rather than firing",
            ArgTypes.BOOLEAN, false, "false");
        private final OptionalArg<PlayerRef> targetArg = this.withOptionalArg("target",
            "Player to act on; defaults to you", ArgTypes.PLAYER_REF);

        public ReleaseCommand()
        {
            super("release", "Let go of a hold started by /ability cast, or --cancel to abandon it");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            PlayerRef targetPlayer = this.targetArg.get(context);
            Ref<EntityStore> subject = subject(context, targetPlayer, ref);
            if (subject == null) return;

            String who = describe(targetPlayer);
            // No attach: a mistyped release must not leave an empty component behind.
            NpcCastIntent intent = subject.getStore().getComponent(subject, NpcCastIntent.getComponentType());
            if (intent == null || !intent.isHolding())
            {
                context.sendMessage(Message.raw(who.equals("you") ? "You are not holding a cast."
                    : who + " is not holding a cast."));
                return;
            }

            boolean cancel = Boolean.TRUE.equals(this.cancelArg.get(context));
            String abilityId = intent.abilityId;
            if (cancel) intent.cancelRequested = true;
            else intent.releaseRequested = true;

            context.sendMessage(Message.raw((cancel ? "Cancelling " : "Releasing ")
                + (abilityId.isEmpty() ? "the hold" : abilityId) + " for " + who + "."));
        }
    }
}
