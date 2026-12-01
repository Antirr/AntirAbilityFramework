package me.antir.abilityframework.builtin.ability3.debug.bench;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.task.ParallelRangeTask;
import com.hypixel.hytale.metrics.metric.HistoricMetric;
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
import me.antir.abilityframework.builtin.ability3.command.SuggestArgType;
import me.antir.abilityframework.builtin.ability3.systems.construct.behavior.AreaSystem;
import me.antir.abilityframework.builtin.ability3.systems.construct.projectile.AbilityProjectileSystem;
import me.antir.abilityframework.builtin.ability3.data.asset.ConstructDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;

/**
 * In-game performance harness:
 * /aaf bench spawn|spawnconstructs|clear|report|reset|parallel|compare|comparec.
 * Spawned load is invisible (no model), damage-free (BenchCount actions only) and
 * group-tagged, so it is safe to run on a live dev world and always fully removable
 * with /aaf bench clear.
 */
public class BenchCommand extends AbstractCommandCollection
{
    private static final String DEFAULT_BOLT = "bench_bolt";
    private static final String DEFAULT_HOVER = "bench_hover";
    private static final String DEFAULT_AREA = "bench_area";
    private static final long SPAWN_SEED = 987654321L;

    public BenchCommand()
    {
        super("bench", "Projectile/construct performance benchmarks");
        this.addSubCommand(new SpawnCommand());
        this.addSubCommand(new SpawnConstructsCommand());
        this.addSubCommand(new ClearCommand());
        this.addSubCommand(new ReportCommand());
        this.addSubCommand(new ResetCommand());
        this.addSubCommand(new ParallelCommand());
        this.addSubCommand(new CompareCommand());
        this.addSubCommand(new CompareConstructsCommand());
    }

    private static SuggestArgType patternType() {
        return SuggestArgType.of("pattern", "ring|rain|up", "ring", "rain", "up");
    }

    private static SuggestArgType projectileType() {
        return new SuggestArgType("construct", "<construct-id>", ConstructDefinitions::ids);
    }

    private static ConstructProgram resolve(CommandContext context, String constructId)
    {
        ConstructProgram def = ConstructDefinitions.get(constructId);
        if (def != null && def.behavior(ProjectileBehavior.class) == null) def = null;
        if (def == null) {
            context.sendMessage(Message.raw("Unknown projectile construct '" + constructId + "'. Known: "
                + String.join(", ", ConstructDefinitions.ids())));
        }
        return def;
    }

    public static class SpawnCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<Integer> countArg = this.withRequiredArg("count", "How many projectiles", ArgTypes.INTEGER);
        private final DefaultArg<String> patternArg = this.withDefaultArg("pattern", "ring | rain | up",
            patternType(), "ring", "ring");
        private final DefaultArg<Float> speedArg = this.withDefaultArg("speed", "Blocks/second; 0 = definition speed",
            ArgTypes.FLOAT, 0.0f, "0");
        private final DefaultArg<String> projectileArg = this.withDefaultArg("projectile", "Projectile asset id",
            projectileType(), DEFAULT_BOLT, DEFAULT_BOLT);

        public SpawnCommand()
        {
            super("spawn", "Spawn benchmark projectiles around you");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            int count = countArg.get(context);
            if (count <= 0) {
                context.sendMessage(Message.raw("Count must be positive."));
                return;
            }
            ConstructProgram def = resolve(context, projectileArg.get(context));
            if (def == null) return;

            if (count > 500_000) {
                context.sendMessage(Message.raw("Heads up: " + count
                    + " entities will stall the spawn tick for several seconds and use a lot of memory."));
            }
            int spawned = BenchSpawner.spawn(store, ref, def, count, patternArg.get(context),
                speedArg.get(context), SPAWN_SEED);
            context.sendMessage(Message.raw("Spawned " + spawned + "x " + def.id + " ("
                + patternArg.get(context) + "), group 'bench'. /aaf bench report for timings."));
        }
    }

    public static class SpawnConstructsCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<Integer> countArg = this.withRequiredArg("count", "How many constructs", ArgTypes.INTEGER);
        private final DefaultArg<String> constructArg = this.withDefaultArg("construct", "Construct asset id",
            projectileType(), DEFAULT_AREA, DEFAULT_AREA);
        private final DefaultArg<Float> radiusArg = this.withDefaultArg("radius", "Scatter disc radius; 0 = grow with count",
            ArgTypes.FLOAT, 0.0f, "0");

        public SpawnConstructsCommand()
        {
            super("spawnconstructs", "Scatter benchmark construct-asset entities around you (bench_area, bench_orbiter)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            int count = countArg.get(context);
            if (count <= 0) {
                context.sendMessage(Message.raw("Count must be positive."));
                return;
            }
            String assetId = constructArg.get(context);
            if (ConstructDefinitions.get(assetId) == null) {
                context.sendMessage(Message.raw("Unknown construct '" + assetId + "'. Known: "
                    + String.join(", ", ConstructDefinitions.ids())));
                return;
            }
            int spawned = BenchSpawner.spawnConstructs(store, ref, assetId, count, radiusArg.get(context), SPAWN_SEED);
            context.sendMessage(Message.raw("Spawned " + spawned + "x " + assetId
                + ", group 'bench'. /aaf bench report for timings, /aaf bench parallel on areas|behaviors to fork."));
        }
    }

    public static class ClearCommand extends AbstractPlayerCommand
    {
        public ClearCommand()
        {
            super("clear", "Remove every spawned benchmark entity in this world");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            int removed = store.getResource(BenchState.getResourceType()).clear(store);
            context.sendMessage(Message.raw("Removed " + removed + " benchmark entities."));
        }
    }

    public static class ResetCommand extends AbstractPlayerCommand
    {
        public ResetCommand()
        {
            super("reset", "Reset benchmark counters");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            BenchCounters.reset();
            context.sendMessage(Message.raw("Benchmark counters reset."));
        }
    }

    public static class ParallelCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> modeArg = this.withRequiredArg("mode", "on | off", ArgTypes.STRING)
            .withSuggestionOverride(SuggestArgType.of("mode", "on|off", "on", "off"));
        private final DefaultArg<String> targetArg = this.withDefaultArg("target", "proj | areas | behaviors | all",
            SuggestArgType.of("target", "proj|areas|behaviors|all", "proj", "areas", "behaviors", "all"), "proj", "proj");

        public ParallelCommand()
        {
            super("parallel", "Toggle parallel (fork/join) ticking per system");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            String mode = modeArg.get(context);
            if (!mode.equalsIgnoreCase("on") && !mode.equalsIgnoreCase("off")) {
                context.sendMessage(Message.raw("Usage: /aaf bench parallel <on|off> [proj|areas|behaviors|all]"));
                return;
            }
            boolean enabled = mode.equalsIgnoreCase("on");
            String target = targetArg.get(context).toLowerCase();
            boolean all = target.equals("all");
            boolean known = all;
            if (all || target.equals("proj")) { AbilityProjectileSystem.setParallelTicking(enabled); known = true; }
            if (all || target.equals("areas")) { AreaSystem.setParallelTicking(enabled); known = true; }
            if (!known) {
                context.sendMessage(Message.raw("Unknown target '" + target + "'. Use proj, areas or all."));
                return;
            }
            context.sendMessage(Message.raw("Parallel ticking: proj " + (AbilityProjectileSystem.isParallelTicking() ? "ON" : "OFF")
                + ", areas " + (AreaSystem.isParallelTicking() ? "ON" : "OFF")
                + " (FJ workers: " + ParallelRangeTask.PARALLELISM + "). Applies to all worlds."));
        }
    }

    public static class ReportCommand extends AbstractPlayerCommand
    {
        public ReportCommand()
        {
            super("report", "Tick + framework system timings and benchmark counters");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            HistoricMetric tickMetric = world.getBufferedTickLengthMetricSet();
            double budgetMs = 1000.0 / world.getTps();
            context.sendMessage(Message.raw("— Bench report: " + world.getName() + " —"));
            context.sendMessage(Message.raw("tick: "
                + BenchMetrics.formatMs(BenchMetrics.averageMs(tickMetric, BenchMetrics.TICK_PERIOD_10S)) + " avg / "
                + BenchMetrics.formatMs(BenchMetrics.maxMs(tickMetric, BenchMetrics.TICK_PERIOD_10S)) + " max (10s window, budget "
                + BenchMetrics.formatMs(budgetMs) + " @ " + world.getTps() + " tps)"));
            context.sendMessage(Message.raw("entities: " + store.getEntityCount()
                + " | bench alive: " + store.getResource(BenchState.getResourceType()).aliveCount()
                + " | parallel: proj " + (AbilityProjectileSystem.isParallelTicking() ? "ON" : "OFF")
                + ", areas " + (AreaSystem.isParallelTicking() ? "ON" : "OFF")
                + " (FJ workers: " + ParallelRangeTask.PARALLELISM + ")"));
            StringBuilder systems = new StringBuilder();
            BenchMetrics.forEachFrameworkSystem(store, (name, metric) -> {
                double avg = BenchMetrics.averageMs(metric, BenchMetrics.SYSTEM_PERIOD_1S);
                if (avg < 0.005) {
                    return; // Idle systems would drown the interesting ones.
                }
                if (systems.length() > 0) {
                    systems.append(" | ");
                }
                systems.append(name).append(' ').append(BenchMetrics.formatMs(avg)).append(" avg / ")
                    .append(BenchMetrics.formatMs(BenchMetrics.maxMs(metric, BenchMetrics.SYSTEM_PERIOD_1S))).append(" max");
            });
            context.sendMessage(Message.raw("systems (1s window): "
                + (systems.length() > 0 ? systems.toString() : "(all idle)")));
            context.sendMessage(Message.raw("counters: " + BenchCounters.format()));
        }
    }

    public static class CompareCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<Integer> countArg = this.withRequiredArg("count", "Projectiles per phase", ArgTypes.INTEGER);
        private final DefaultArg<Integer> secondsArg = this.withDefaultArg("seconds", "Phase length in seconds",
            ArgTypes.INTEGER, 8, "8");
        // "up" by default: terrain-independent, so the full count stays alive for the
        // whole phase (ring/rain in wooded terrain lost ~96% to early block hits and
        // ended up benchmarking the survivors).
        private final DefaultArg<String> patternArg = this.withDefaultArg("pattern", "ring | rain | up",
            patternType(), "up", "up");
        private final DefaultArg<String> projectileArg = this.withDefaultArg("projectile", "Projectile asset id",
            projectileType(), DEFAULT_HOVER, DEFAULT_HOVER);

        public CompareCommand()
        {
            super("compare", "A/B sequential vs parallel ticking with identical spawns");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            int count = countArg.get(context);
            if (count <= 0) {
                context.sendMessage(Message.raw("Count must be positive."));
                return;
            }
            ConstructProgram def = resolve(context, projectileArg.get(context));
            if (def == null) return;

            int seconds = secondsArg.get(context);
            // Sample window (1s) should land while projectiles are still flying — warn, don't block.
            float lifetime = def.lifetimeSeconds.get(1);
            if (lifetime > 0 && seconds >= lifetime) {
                context.sendMessage(Message.raw("Warning: phase of " + seconds + "s outlives " + def.id + " ("
                    + lifetime + "s) — the sample window will measure after expiry."));
            }
            String error = BenchCompare.start(store, ref, def, count, seconds, patternArg.get(context),
                line -> playerRef.sendMessage(Message.raw(line)));
            if (error != null) {
                context.sendMessage(Message.raw(error));
            }
        }
    }

    public static class CompareConstructsCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<Integer> countArg = this.withRequiredArg("count", "Constructs per phase", ArgTypes.INTEGER);
        private final DefaultArg<Integer> secondsArg = this.withDefaultArg("seconds", "Phase length in seconds",
            ArgTypes.INTEGER, 8, "8");
        private final DefaultArg<String> constructArg = this.withDefaultArg("construct", "Construct asset id",
            projectileType(), DEFAULT_AREA, DEFAULT_AREA);
        private final DefaultArg<Float> radiusArg = this.withDefaultArg("radius", "Scatter disc radius; 0 = grow with count",
            ArgTypes.FLOAT, 0.0f, "0");

        public CompareConstructsCommand()
        {
            super("comparec", "A/B sequential vs parallel construct (area/behavior) ticking with identical scatters");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                               PlayerRef playerRef, World world)
        {
            int count = countArg.get(context);
            if (count <= 0) {
                context.sendMessage(Message.raw("Count must be positive."));
                return;
            }
            String assetId = constructArg.get(context);
            var def = ConstructDefinitions.get(assetId);
            if (def == null) {
                context.sendMessage(Message.raw("Unknown construct '" + assetId + "'. Known: "
                    + String.join(", ", ConstructDefinitions.ids())));
                return;
            }
            int seconds = secondsArg.get(context);
            // Sample window (1s) should land while the constructs are still alive — warn, don't block.
            float lifetime = def.lifetimeSeconds.get(1);
            if (lifetime > 0 && seconds >= lifetime) {
                context.sendMessage(Message.raw("Warning: phase of " + seconds + "s outlives " + assetId + " ("
                    + lifetime + "s) — the sample window will measure after expiry."));
            }
            String error = BenchConstructCompare.start(store, ref, assetId, count, seconds, radiusArg.get(context),
                line -> playerRef.sendMessage(Message.raw(line)));
            if (error != null) {
                context.sendMessage(Message.raw(error));
            }
        }
    }
}
