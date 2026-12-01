package me.antir.abilityframework.castbench;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import java.util.List;
import java.util.Locale;

/**
 * {@code /castbench run <entities> [seconds] [linger] [casts] [combo] [ballast] [rounds] [seed]}
 * and {@code /castbench stop}. Runs three holder modes on the same seeded schedule:
 * {@code Always} (permanent component), {@code Toggle} (added per cast, removed at its end) and
 * {@code Linger<n>} (removed only after {@code n} idle ticks).
 */
public class CastBenchCommand extends AbstractCommandCollection
{
    public CastBenchCommand()
    {
        super("castbench", "Cast holder layout benchmark (always present vs toggled)");
        this.addSubCommand(new RunCommand());
        this.addSubCommand(new StopCommand());
    }

    public static class RunCommand extends AbstractPlayerCommand
    {
        private static final int MAX_ENTITIES = 100_000;
        private static final int SETTLE_TICKS = 30;
        private static final int MIN_DURATION = 6;    // a tap
        private static final int MAX_DURATION = 90;   // a 3 s charge
        private static final int COMBO_GAP_MAX = 15;  // follow-up within half a second

        private final RequiredArg<Integer> entitiesArg =
                this.withRequiredArg("entities", "Casters to spawn per mode", ArgTypes.INTEGER);
        private final DefaultArg<Integer> secondsArg =
                this.withDefaultArg("seconds", "Sampled seconds per mode", ArgTypes.INTEGER, 20, "20");
        private final DefaultArg<Integer> lingerArg =
                this.withDefaultArg("linger", "Idle ticks the lingering mode keeps the component", ArgTypes.INTEGER, 30, "30");
        private final DefaultArg<Double> castsArg =
                this.withDefaultArg("casts", "Average casts per caster per minute", ArgTypes.DOUBLE, 6.0, "6");
        private final DefaultArg<Double> comboArg =
                this.withDefaultArg("combo", "Chance a cast is followed by a quick second cast", ArgTypes.DOUBLE, 0.3, "0.3");
        private final DefaultArg<Integer> ballastArg =
                this.withDefaultArg("ballast", "Extra components per caster (archetype width)", ArgTypes.INTEGER, 16, "16");
        private final DefaultArg<Integer> roundsArg =
                this.withDefaultArg("rounds", "Times to cycle through the modes (best round is reported)", ArgTypes.INTEGER, 2, "2");
        private final DefaultArg<Integer> seedArg =
                this.withDefaultArg("seed", "Schedule seed", ArgTypes.INTEGER, 1, "1");

        public RunCommand()
        {
            super("run", "Spawn casters and compare cast holder layouts under random load");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            int entities = entitiesArg.get(context);
            int seconds = Math.max(1, secondsArg.get(context));
            int linger = Math.max(1, lingerArg.get(context));
            int ballast = Math.clamp(ballastArg.get(context), 0, CastBench.maxBallast());
            int rounds = Math.max(1, roundsArg.get(context));
            if (entities <= 0 || entities > MAX_ENTITIES)
            {
                context.sendMessage(Message.raw("entities must be 1.." + String.format("%,d", MAX_ENTITIES) + "."));
                return;
            }

            CastBenchState state = store.getResource(CastBench.stateType());
            if (!state.isIdle())
            {
                context.sendMessage(Message.raw("A cast bench is already running here (" + state.phase() + "). /castbench stop first."));
                return;
            }
            TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
            if (transform == null) return;

            int tps = world.getTps();
            int warm = 2 * tps;
            int sample = seconds * tps;
            CastBenchSchedule schedule = CastBenchSchedule.build(new CastBenchSchedule.Params(
                    entities, warm + sample + 1, seedArg.get(context), castsArg.get(context), comboArg.get(context),
                    COMBO_GAP_MAX, MIN_DURATION, MAX_DURATION, tps));

            List<CastBenchState.Mode> modes = List.of(
                    new CastBenchState.Mode("Always", false, 0),
                    new CastBenchState.Mode("Toggle", true, 0),
                    new CastBenchState.Mode("Linger" + linger, true, linger));
            Vector3d at = new Vector3d(transform.getPosition()).add(0.0, 1.0, 0.0);
            state.begin(new CastBenchState.Config(entities, ballast, SETTLE_TICKS, warm, sample, rounds, modes, at,
                    line -> playerRef.sendMessage(Message.raw(line))), schedule);

            context.sendMessage(Message.raw(String.format(Locale.ROOT,
                    "Cast bench: %,d casters, %,d presses over %ds per mode, %d modes x %d round(s). Results follow per mode.",
                    entities, schedule.size(), seconds + 2, modes.size(), rounds)));
        }
    }

    public static class StopCommand extends AbstractPlayerCommand
    {
        public StopCommand()
        {
            super("stop", "Abort a cast bench run and despawn its casters");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            CastBenchState state = store.getResource(CastBench.stateType());
            int removed = CastBenchDriver.despawn(store, state);
            state.phase = CastBenchState.Phase.IDLE;
            context.sendMessage(Message.raw("Cast bench stopped; despawned " + removed + " casters."));
        }
    }
}
