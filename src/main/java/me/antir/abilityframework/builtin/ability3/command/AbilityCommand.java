package me.antir.abilityframework.builtin.ability3.command;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.physics.util.PhysicsMath;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityLevelUpEvent;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.core.spawn.OwnerLostPolicies;
import me.antir.abilityframework.builtin.ability3.component.ResolvedSlots;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.component.construct.AbilitiesInit;
import me.antir.abilityframework.builtin.ability3.component.construct.SummonInit;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;
import me.antir.abilityframework.builtin.ability3.debug.CastTrace;
import me.antir.abilityframework.builtin.ability3.api.events.runner.CastStopEvent;
import me.antir.abilityframework.builtin.ability3.api.events.runner.RunnerStopEvent;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.forge.commands.ForgeCommand;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialRegistry;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastRequestEvent;

import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.builtin.ability3.data.asset.ModifierAsset;
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;
import me.antir.abilityframework.builtin.ability3.util.AbilityProgression;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityLocks;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityModifiers;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ModifierLedger;
import me.antir.abilityframework.builtin.ability3.component.construct.SummonSpawner;
import me.antir.abilityframework.builtin.ability3.debug.bench.BenchCommand;
import org.joml.Vector3d;

import java.util.UUID;

/** Dev commands: /aaf learn|unlearn|cast|list|slot|debug. */
public class AbilityCommand extends AbstractCommandCollection
{
    static final String ALL = "all";

    public AbilityCommand()
    {
        super("aaf", "Antir ability framework commands");
        this.addSubCommand(new LearnCommand());
        this.addSubCommand(new UnlearnCommand());
        this.addSubCommand(new CastCommand());
        this.addSubCommand(new ListCommand());
        this.addSubCommand(new ToggleCommand());
        this.addSubCommand(new LockCommand());
        this.addSubCommand(new TalentCommand());
        this.addSubCommand(new ModCommand());
        this.addSubCommand(new SlotCommand());
        this.addSubCommand(new XpCommand());
        this.addSubCommand(new LevelCommand());
        this.addSubCommand(new DebugCommand());
        this.addSubCommand(new InspectCommand());
        this.addSubCommand(new VfxCommand());
        this.addSubCommand(new ClusterCommand());
        this.addSubCommand(new BenchCommand());
        this.addSubCommand(new ForgeCommand());
        this.addSubCommand(new RunnersCommand());
        this.addSubCommand(new TraceCommand());
        this.addSubCommand(new SummonCommand());
        this.addSubCommand(new GrabberCommand());
        this.addSubCommand(new NpcTestCommand());
        this.addSubCommand(new RadialCommand());
        this.addSubCommand(new SummonRadialCommand());
    }

    /**
     * Opens one of the AbilityRadial module's registered wheels.
     *
     * <p>Both wheels now live in the registry, so these two commands are the same three lines with a
     * different name — and the slice-ordering subcommand that used to sit beside them has moved out
     * to {@code /radial}, which serves every wheel rather than only the ability ones.
     */
    private static void openMenu(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref,
                                 String menu, String whenEmpty)
    {
        RadialRegistry.RadialSource source = RadialRegistry.get(menu);
        if (source == null)
        {
            context.sendMessage(Message.raw("The AbilityRadial module is not loaded."));
            return;
        }
        if (!RadialRegistry.open(new RadialContext(ref, store), menu, "", ""))
            context.sendMessage(Message.raw(whenEmpty));
    }

    /** /aaf radial — opens the ability radial menu for your active loadout bar (test). */
    public static class RadialCommand extends AbstractPlayerCommand
    {
        public RadialCommand()
        {
            super("radial", "Open the ability radial menu for your active bar");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            openMenu(context, store, ref, "AbilityBar",
                "Nothing slotted in your active bar — /aaf slot set <slot> <ability>");
        }
    }

    /** /aaf summonradial — opens a radial of every summon you've learned (test). */
    public static class SummonRadialCommand extends AbstractPlayerCommand
    {
        public SummonRadialCommand()
        {
            super("summonradial", "Open a radial of every summon you have learned");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            openMenu(context, store, ref, "Summons",
                "You haven't learned any summons (abilities tagged \"Summon\").");
        }
    }

    /**
     * /aaf summon &lt;role&gt; — spike command: spawns a friendly, owned engine NPC of the
     * given Role a couple blocks in front of you (Pretamed, no leash/lifetime). The
     * quickest way to probe which Role ids exist and confirm owned-NPC spawning works.
     */
    public static class SummonCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> roleArg = this.withRequiredArg("role", "Engine NPC Role id", ArgTypes.STRING)
            .withSuggestionOverride(new SuggestArgType("role", "<role>", () -> NPCPlugin.get().getRoleTemplateNames(true)));

        public SummonCommand()
        {
            super("summon", "Summon a friendly owned NPC of the given role (spike/test)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String role = roleArg.get(context);
            if (!NPCPlugin.get().hasRoleName(role))
            {
                java.util.List<String> names = NPCPlugin.get().getRoleTemplateNames(true);
                String sample = names.size() > 15 ? String.join(", ", names.subList(0, 15)) + ", …" : String.join(", ", names);
                context.sendMessage(Message.raw("Unknown role '" + role + "'. Spawnable roles: " + sample));
                return;
            }
            int roleIndex = NPCPlugin.get().getIndex(role);

            TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
            if (transform == null)
            {
                context.sendMessage(Message.raw("No transform on caster."));
                return;
            }
            HeadRotation head = store.getComponent(ref, HeadRotation.getComponentType());
            float yaw = head != null ? head.getRotation().yaw() : transform.getRotation().yaw();
            Vector3d position = new Vector3d(transform.getPosition())
                .add(PhysicsMath.headingX(yaw) * 2.0, 0.0, PhysicsMath.headingZ(yaw) * 2.0);
            Rotation3f rotation = new Rotation3f(0.0f, yaw, 0.0f);

            UUIDComponent uuidComp = store.getComponent(ref, UUIDComponent.getComponentType());
            UUID ownerUuid = uuidComp != null ? uuidComp.getUuid() : null;

            Ref<EntityStore> spawned = SummonSpawner.spawn(store, ref, ownerUuid, roleIndex, position, rotation,
                "cmd_summon", "cmd_summon", 1, 0L, 0.0f, OwnerLostPolicies.DESUMMON.policyName(), 0.0f,
                new SummonInit[0], 0.0f);

            context.sendMessage(Message.raw(spawned != null
                ? "Summoned " + role + " (owned by you)"
                : "Spawn rejected for '" + role + "' — no valid ground/space near you, or role isn't spawnable. Try open ground."));
        }
    }

    /**
     * /aaf grabber &lt;role&gt; — spawns a dummy NPC of the given Role a couple blocks in
     * front of you and arms it with {@code rt_grabber}, so it autonomously grabs and
     * THROWS the nearest player (you) every few seconds — a real second entity running
     * the full foreign Held→Thrown grip cascade. The faithful way to test rt_escape /
     * being-thrown without a second player: stand near it, get grabbed, then
     * {@code /aaf cast rt_escape} to break free (or {@code /aaf runners} to watch the
     * Thrown runner tick down). The dummy auto-despawns after two minutes; kill it or
     * walk out of range to stop the grabs.
     */
    public static class GrabberCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> roleArg = this.withRequiredArg("role", "Engine NPC Role id for the dummy", ArgTypes.STRING)
            .withSuggestionOverride(new SuggestArgType("role", "<role>", () -> NPCPlugin.get().getRoleTemplateNames(true)));

        public GrabberCommand()
        {
            super("grabber", "Spawn a dummy NPC that grabs and throws you (tests rt_escape against a real grab)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String role = roleArg.get(context);
            if (!NPCPlugin.get().hasRoleName(role))
            {
                java.util.List<String> names = NPCPlugin.get().getRoleTemplateNames(true);
                String sample = names.size() > 15 ? String.join(", ", names.subList(0, 15)) + ", …" : String.join(", ", names);
                context.sendMessage(Message.raw("Unknown role '" + role + "'. Spawnable roles: " + sample));
                return;
            }
            if (AbilityDefinitions.get("rt_grabber") == null)
            {
                context.sendMessage(Message.raw("Missing ability asset: rt_grabber (is the runnertest pack deployed?)"));
                return;
            }
            int roleIndex = NPCPlugin.get().getIndex(role);

            TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
            if (transform == null)
            {
                context.sendMessage(Message.raw("No transform on caster."));
                return;
            }
            HeadRotation head = store.getComponent(ref, HeadRotation.getComponentType());
            float yaw = head != null ? head.getRotation().yaw() : transform.getRotation().yaw();
            Vector3d position = new Vector3d(transform.getPosition())
                .add(PhysicsMath.headingX(yaw) * 2.0, 0.0, PhysicsMath.headingZ(yaw) * 2.0);
            Rotation3f rotation = new Rotation3f(0.0f, yaw + 180.0f, 0.0f);

            UUIDComponent uuidComp = store.getComponent(ref, UUIDComponent.getComponentType());
            UUID ownerUuid = uuidComp != null ? uuidComp.getUuid() : null;

            // Arm the dummy with rt_grabber via the "Abilities" SummonInit: it learns and
            // fires the grab through the same request funnel players use (Origin.AI), every
            // ~5s, sphere-targeting the nearest player. No leash so it stays put; auto-despawn.
            SummonInit[] inits =
            {
                AbilitiesInit.of(
                    new String[] { "rt_grabber" }, 1, 5.0f, 1.0f, 1.0f)
            };
            Ref<EntityStore> spawned = SummonSpawner.spawn(store, ref, ownerUuid, roleIndex, position, rotation,
                "cmd_grabber", "cmd_grabber", 1, 0L, 0.0f, OwnerLostPolicies.DESUMMON.policyName(), 0.0f, inits, 120.0f);

            context.sendMessage(Message.raw(spawned != null
                ? "Spawned a " + role + " grabber dummy — stand near it; it grabs + throws you every ~5s. Break free with /aaf cast rt_escape."
                : "Spawn rejected for '" + role + "' — no valid ground/space near you, or role isn't spawnable. Try open ground."));
        }
    }

    /**
     * /aaf npctest &lt;role&gt; — spawns an UNOWNED (so it will fight you) NPC of the given
     * Role in front of you and teaches it the NPC test kit (npc_bolt / npc_slam /
     * npc_beam) through the normal learn path. Point it at the bundled
     * {@code AAF_Test_Caster} / {@code AAF_Test_Channeler} roles: their CAEs pick the
     * kit through the {@code CastAbility}/{@code ReleaseAbility}/{@code StopAbility}
     * combat actions, gated on {@code AbilityReady}/{@code CombatTime}/
     * {@code TargetPowerRatio} conditions. Works on any role — the book learn succeeds
     * regardless, the CAE wiring is what makes it cast.
     */
    public static class NpcTestCommand extends AbstractPlayerCommand
    {
        private static final String[] TEST_KIT = { "npc_bolt", "npc_slam", "npc_beam" };

        private final RequiredArg<String> roleArg = this.withRequiredArg("role", "Engine NPC Role id", ArgTypes.STRING)
            .withSuggestionOverride(new SuggestArgType("role", "<role>", () -> NPCPlugin.get().getRoleTemplateNames(true)));

        public NpcTestCommand()
        {
            super("npctest", "Spawn a hostile ability-casting test NPC (AAF_Test_Caster / AAF_Test_Channeler)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String role = roleArg.get(context);
            if (!NPCPlugin.get().hasRoleName(role))
            {
                context.sendMessage(Message.raw("Unknown role '" + role + "'. Try AAF_Test_Caster or AAF_Test_Channeler."));
                return;
            }

            TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
            if (transform == null)
            {
                context.sendMessage(Message.raw("No transform on caster."));
                return;
            }
            HeadRotation head = store.getComponent(ref, HeadRotation.getComponentType());
            float yaw = head != null ? head.getRotation().yaw() : transform.getRotation().yaw();
            Vector3d position = new Vector3d(transform.getPosition())
                .add(PhysicsMath.headingX(yaw) * 4.0, 0.0, PhysicsMath.headingZ(yaw) * 4.0);
            Rotation3f rotation = new Rotation3f(0.0f, yaw + 180.0f, 0.0f);

            var spawned = NPCPlugin.get().spawnNPC(store, role, null, position, rotation);
            if (spawned == null)
            {
                context.sendMessage(Message.raw("Spawn rejected for '" + role + "' — no valid ground/space near you. Try open ground."));
                return;
            }

            // Real book usage (not forced casts): the NPC learns the kit like a player would.
            for (String abilityId : TEST_KIT)
                AbilityApi.learn(store, spawned.first(), abilityId, 1);

            context.sendMessage(Message.raw("Spawned " + role + " with the NPC test kit learned ("
                + String.join(", ", TEST_KIT) + "). It will pick abilities via its CombatActionEvaluator."));
        }
    }

    /**
     * /aaf inspect &lt;ability&gt; — live runtime view of one learned ability plus
     * whatever is casting right now: level/XP, enabled, current state, cooldown
     * charges and remaining seconds, and the active cast's phase + progress. The
     * "what is it actually doing?" command.
     */
    public static class InspectCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());

        public InspectCommand()
        {
            super("inspect", "Show an ability's live runtime state (level, state, cooldown, active cast)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String abilityId = abilityArg.get(context);
            if (!AbilityBooks.knows(store, ref, abilityId))
            {
                // A learned-but-locked ability is still in the book (shown LOCKED below); unknown = truly not learned.
                context.sendMessage(Message.raw("Not learned: " + abilityId));
                return;
            }
            var program = AbilityBooks.programOf(store, ref, abilityId, AbilityDefinitions.generation());
            if (program == null)
            {
                context.sendMessage(Message.raw(abilityId + ": no compiled program (definition missing/failed)"));
                return;
            }

            long tick = world.getTick();
            int tps = world.getTps();
            int level = AbilityBooks.level(store, ref, abilityId, program);

            StringBuilder sb = new StringBuilder("[").append(abilityId).append("] lvl ").append(level)
                .append('/').append(program.maxLevel);
            if (level < program.maxLevel)
                sb.append(" (xp ").append(AbilityBooks.experienceOf(store, ref, abilityId)).append('/')
                    .append(AbilityProgression.xpForNextLevel(program, level)).append(')');
            if (!AbilityBooks.isEnabled(store, ref, abilityId)) sb.append(" DISABLED");
            if (AbilityBooks.isLocked(store, ref, abilityId, program))
                sb.append(" LOCKED BY ").append(String.join(", ", AbilityBooks.lockSourcesFor(store, ref, abilityId, program)));
            if (!AbilityBooks.isCurrentStateUsable(store, ref, abilityId, program)) sb.append(" STATE-LOCKED");
            if (program.passive) sb.append(" passive");
            if (program.hasStates()) sb.append(" | state: ").append(AbilityBooks.state(store, ref, abilityId, program.defaultStateName));
            context.sendMessage(Message.raw(sb.toString()));

            int cooldownTicks = Math.max(0, Math.round(program.cooldownSeconds.get(level) * tps));
            AbilityBooks.refillCharges(store, ref, abilityId, tick, cooldownTicks, tps);
            int used = AbilityBooks.chargesUsed(store, ref, abilityId);
            StringBuilder cd = new StringBuilder("cooldown: ").append(program.maxCharges - used)
                .append('/').append(program.maxCharges).append(" charge(s) ready");
            if (used > 0)
            {
                float remaining = Math.max(0.0f, (AbilityBooks.nextChargeTick(store, ref, abilityId) - tick) / (float) tps);
                cd.append(String.format(", next in %.1fs", remaining));
            }
            context.sendMessage(Message.raw(cd.toString()));

            // Per-move view: bind slot, unlock state, independent cooldown, live override marker.
            if (program.hasMoves())
            {
                var slots = store.getComponent(ref, ResolvedSlots.getComponentType());
                for (var move : program.moves)
                {
                    StringBuilder line = new StringBuilder("  move ").append(move.name);
                    line.append(move.bindIndex >= 0 ? " [" + program.moveBinds[move.bindIndex] + "]" : " [override-only]");
                    if (!AbilityBooks.isStateUsable(store, ref, abilityId, move.unlockIndex, program)) line.append(" LOCKED");
                    long remaining = AbilityBooks.moveCooldownRemaining(store, ref, abilityId, move.index, tick);
                    line.append(remaining > 0 ? String.format(" cd %.1fs", remaining / (float) tps) : " ready");
                    if (slots != null && move.bindIndex >= 0 && slots.override(program, move.bindIndex) == move.index)
                        line.append(" <- active override");
                    context.sendMessage(Message.raw(line.toString()));
                }
            }

            var casts = store.getComponent(ref, CastState.getComponentType());
            var runners = store.getComponent(ref, Runners.getComponentType());
            boolean noCasts = casts == null || casts.isEmpty();
            boolean noRunners = runners == null || runners.isEmpty();
            if (noCasts && noRunners)
            {
                context.sendMessage(Message.raw("live: none"));
                return;
            }
            if (!noCasts)
            {
                for (int i = 0; i < casts.count(); i++)
                {
                    var cast = casts.at(i);
                    var segment = cast.segment();
                    context.sendMessage(Message.raw("cast C" + cast.id + ": "
                        + (cast.program != null ? cast.program.id : "?")
                        + " — " + (segment != null ? segment.label() : "?")
                        + ", lane " + Lanes.name(cast.lane)
                        + " band " + cast.band + ", " + remaining(cast.endTick, tick, tps, "until released")
                        + pulseNote(cast.nextPulseTick, tick, tps)
                        + (cast.isInterruptible() ? "" : ", uninterruptible")));
                }
            }
            for (int i = 0; !noRunners && i < runners.count(); i++)
            {
                var runner = runners.at(i);
                context.sendMessage(Message.raw("runner R" + runner.id + ": "
                    + (runner.program != null ? runner.program.id : "?") + " — " + shapeOf(runner)
                    + ", lane " + Lanes.name(runner.lane)
                    + " band " + runner.band + ", " + remaining(runner.endTick, tick, tps, "until released")
                    + pulseNote(runner.nextPulseTick, tick, tps)
                    + (runner.isInterruptible() ? "" : ", uninterruptible")));
            }
        }
    }

    private static String shapeOf(Runner runner)
    {
        return switch (runner.kind)
        {
            case Runner.KIND_CHANNEL -> "Channel(action)";
            case Runner.KIND_WINDUP -> "Windup(action)";
            case Runner.KIND_HOLDER -> "Holder";
            default -> "?" + runner.kind;
        };
    }

    private static String remaining(long endTick, long tick, int tps, String endless)
    {
        return endTick == Long.MAX_VALUE
            ? endless
            : String.format("%.1fs left", Math.max(0.0f, (endTick - tick) / (float) tps));
    }

    private static String pulseNote(long nextPulseTick, long tick, int tps)
    {
        return nextPulseTick != Long.MAX_VALUE
            ? String.format(", next pulse in %.1fs", Math.max(0.0f, (nextPulseTick - tick) / (float) tps))
            : "";
    }

    /**
     * /aaf runners [stoplane] [mode] — the runner test surface: lists YOUR live runners
     * (lane, band, shape, time left), or stops every runner in a lane ("/aaf runners
     * Held", "/aaf runners Thrown Complete") — the manual escape/cancel for testing
     * victim-side states without authoring an escape art first.
     */
    public static class RunnersCommand extends AbstractPlayerCommand
    {
        private final DefaultArg<String> stopArg =
            this.withDefaultArg("stoplane", "Lane to STOP on yourself; omit to just list", ArgTypes.STRING, "", "list");
        private final DefaultArg<String> modeArg =
            this.withDefaultArg("mode", "Interrupt (cleanup only, default) or Complete (continuation runs)",
                ArgTypes.STRING, "Interrupt", "Interrupt");

        public RunnersCommand()
        {
            super("runners", "List your live runners, or stop a lane (/aaf runners [lane] [Interrupt|Complete])");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            var casts = store.getComponent(ref, CastState.getComponentType());
            var runners = store.getComponent(ref, Runners.getComponentType());
            String stopLane = stopArg.get(context);
            if (!stopLane.isEmpty())
            {
                int lane = Lanes.idOrNone(stopLane);
                if (lane == Lanes.NONE)
                {
                    context.sendMessage(Message.raw("Unknown lane '" + stopLane + "' (lanes intern on first use — case-sensitive)"));
                    return;
                }
                boolean complete = modeArg.get(context).equals("Complete");
                byte reason = complete ? RunnerOps.END_COMPLETE : RunnerOps.END_INTERRUPT;
                // Route through the cascade events: the stop systems hold the proper command
                // buffer; stale ids fizzle if something ends them first. Selecting by LANE rather
                // than by id is what lets one command reach both containers.
                int stopped = 0;
                for (int i = 0; casts != null && i < casts.count(); i++)
                {
                    var cast = casts.at(i);
                    if (cast.lane != lane || cast.isEnding()) continue;
                    store.invoke(ref, new CastStopEvent(cast.id, reason));
                    stopped++;
                }
                for (int i = 0; runners != null && i < runners.count(); i++)
                {
                    var runner = runners.at(i);
                    if (runner.lane != lane || runner.isEnding()) continue;
                    store.invoke(ref, new RunnerStopEvent(runner.id, reason));
                    stopped++;
                }
                context.sendMessage(Message.raw(stopped > 0
                    ? "Stopping " + stopped + " entry(s) in lane " + stopLane + " (" + (complete ? "Complete" : "Interrupt") + ")"
                    : "Nothing live in lane " + stopLane));
                return;
            }

            boolean noCasts = casts == null || casts.isEmpty();
            boolean noRunners = runners == null || runners.isEmpty();
            if (noCasts && noRunners)
            {
                context.sendMessage(Message.raw("live: none"));
                return;
            }
            long tick = world.getTick();
            int tps = world.getTps();
            for (int i = 0; !noCasts && i < casts.count(); i++)
            {
                var cast = casts.at(i);
                var segment = cast.segment();
                context.sendMessage(Message.raw("C" + cast.id + " " + (cast.program != null ? cast.program.id : "?")
                    + " — " + (segment != null ? segment.label() : "?") + ", lane " + Lanes.name(cast.lane)
                    + " band " + cast.band + ", " + remaining(cast.endTick, tick, tps, "until stopped")
                    + (cast.isHeld() ? " [held]" : "")
                    + (cast.isInterruptible() ? "" : " [uninterruptible]")));
            }
            for (int i = 0; !noRunners && i < runners.count(); i++)
            {
                var runner = runners.at(i);
                context.sendMessage(Message.raw("R" + runner.id + " " + (runner.program != null ? runner.program.id : "?")
                    + " — " + shapeOf(runner) + ", lane " + Lanes.name(runner.lane)
                    + " band " + runner.band + ", " + remaining(runner.endTick, tick, tps, "until stopped")
                    + ((runner.flags & Runner.FLAG_FOREIGN) != 0 ? " [foreign]" : "")
                    + (runner.isInterruptible() ? "" : " [uninterruptible]")));
            }
        }
    }

    /**
     * /aaf trace — toggles the FRAMEWORK's dispatch narration for you: press
     * resolution, runner starts/transitions/ends, bind swaps, combo hints, queued
     * presses, variant flips. The runtime-visibility half of the runnertest kit — no
     * Notify actions needed in content.
     */
    public static class TraceCommand extends AbstractPlayerCommand
    {
        public TraceCommand()
        {
            super("trace", "Toggle dispatch/runner trace messages for yourself");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            boolean on = CastTrace.toggle(store, ref);
            context.sendMessage(Message.raw(on
                ? "trace ON — the framework will narrate dispatch decisions to you"
                : "trace off"));
        }
    }

    /** /aaf xp &lt;ability&gt; &lt;amount&gt; — grants XP through the event pipeline. */
    public static class XpCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<Integer> amountArg = this.withRequiredArg("amount", "XP amount", ArgTypes.INTEGER);

        public XpCommand()
        {
            super("xp", "Grant ability experience (fires AbilityExperienceEvent/AbilityLevelUpEvent)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String abilityId = abilityArg.get(context);
            if (!AbilityBooks.knows(store, ref, abilityId)) {
                context.sendMessage(Message.raw("Not learned: " + abilityId));
                return;
            }
            var program = AbilityBooks.programOf(store, ref, abilityId, AbilityDefinitions.generation());
            if (program == null) {
                context.sendMessage(Message.raw("No compiled program for " + abilityId));
                return;
            }
            int gained = AbilityProgression.grantExperience(
                store, null, ref, abilityId, amountArg.get(context));
            int level = AbilityBooks.level(store, ref, abilityId);
            String progress = level >= program.maxLevel
                ? "max"
                : AbilityBooks.experienceOf(store, ref, abilityId) + "/"
                    + AbilityProgression.xpForNextLevel(program, level);
            context.sendMessage(Message.raw(abilityId + ": lvl " + level + " (xp " + progress + ")"
                + (gained > 0 ? " — +" + gained + " level" + (gained > 1 ? "s" : "") + "!" : "")));
        }
    }

    /** /aaf level &lt;ability&gt; &lt;level&gt; — sets the level directly (testing). */
    public static class LevelCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<Integer> levelArg = this.withRequiredArg("level", "New level", ArgTypes.INTEGER);

        public LevelCommand()
        {
            super("level", "Set a learned ability's level");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String abilityId = abilityArg.get(context);
            int slot = AbilityBooks.slotOf(store, ref, abilityId);
            if (slot < 0) {
                context.sendMessage(Message.raw("Not learned: " + abilityId));
                return;
            }
            var program = AbilityBooks.program(store, ref, slot, AbilityDefinitions.generation());
            int max = program != null ? program.maxLevel : Integer.MAX_VALUE;
            int level = Math.max(1, Math.min(levelArg.get(context), max));
            int oldLevel = AbilityBooks.level(store, ref, abilityId);
            AbilityBooks.setLevel(store, null, ref, abilityId, level);
            AbilityBooks.setExperience(store, null, ref, abilityId, 0);

            // Announce it the same way earning the level does. Setting the field silently made this
            // command a worse-than-useless test tool: everything downstream of levelling — OnLevelUp
            // moves, stat modifiers keyed to rank — simply would not run, so the command reported a
            // level the rest of the game had never been told about.
            if (level != oldLevel)
                store.invoke(ref, new AbilityLevelUpEvent(abilityId, slot, oldLevel, level));
            context.sendMessage(Message.raw(abilityId + " set to lvl " + level
                + (program != null && level >= program.maxLevel ? " (max)" : "")));
        }
    }

    /** /aaf debug — query shapes (sphere/frustum/ray) + per-hit damage reports. */
    public static class DebugCommand extends AbstractPlayerCommand
    {
        public DebugCommand()
        {
            super("debug", "Toggle ability debug visuals and damage reports");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            boolean on = AbilityDebug.toggle();
            if (on) {
                // Immediate self-test: if this sphere doesn't appear, shape rendering
                // itself is unavailable and the per-ability shapes won't show either.
                var transform = store.getComponent(ref,
                    com.hypixel.hytale.server.core.modules.entity.component.TransformComponent.getComponentType());
                if (transform != null) {
                    AbilityDebug.sphere(world,
                        new org.joml.Vector3d(transform.getPosition()).add(0.0, 1.0, 0.0), 1.0f);
                }
            }
            context.sendMessage(Message.raw("Ability debug " + (on ? "ON" : "OFF")
                + (on ? " — a test sphere should appear on you; query/projectile shapes draw in-world, hits report in chat" : "")));
        }
    }

    /** Loaded ability ids for tab-completion. */
    static SuggestArgType abilityIds()
    {
        return new SuggestArgType("ability", "<ability-id>", AbilityDefinitions::ids);
    }

    /** Loaded ability ids plus the "all" shorthand. */
    static SuggestArgType abilityIdsOrAll()
    {
        return new SuggestArgType("ability", "<ability-id>|all", () -> {
            java.util.ArrayList<String> ids = new java.util.ArrayList<>(AbilityDefinitions.ids());
            ids.add(ALL);
            return ids;
        });
    }

    public static class ToggleCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id, or 'all'", ArgTypes.STRING)
            .withSuggestionOverride(abilityIdsOrAll());

        public ToggleCommand()
        {
            super("toggle", "Enable/disable a learned ability (disabled abilities cannot cast or trigger)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String abilityId = abilityArg.get(context);
            int slotCount = AbilityBooks.slotCount(store, ref);
            if (ALL.equalsIgnoreCase(abilityId)) {
                if (slotCount == 0) {
                    context.sendMessage(Message.raw("Nothing learned to toggle."));
                    return;
                }
                int enabled = 0;
                int disabled = 0;
                for (int slot = 0; slot < slotCount; slot++) {
                    String id = AbilityBooks.abilityId(store, ref, slot);
                    boolean next = !AbilityBooks.isEnabled(store, ref, id);
                    AbilityBooks.setEnabled(store, ref, id, next);
                    if (next) {
                        enabled++;
                    } else {
                        disabled++;
                    }
                }
                context.sendMessage(Message.raw("Toggled all: " + enabled + " enabled, " + disabled + " disabled"));
                return;
            }
            if (!AbilityBooks.knows(store, ref, abilityId)) {
                context.sendMessage(Message.raw("Not learned: " + abilityId));
                return;
            }
            boolean next = !AbilityBooks.isEnabled(store, ref, abilityId);
            AbilityBooks.setEnabled(store, ref, abilityId, next);
            context.sendMessage(Message.raw(abilityId + " is now " + (next ? "enabled" : "disabled")));
        }
    }

    /**
     * /aaf lock — the sourced-lock test bench. Grants (or lifts) exactly the {@code LockGrant} a
     * domain's SuppressAbilities action grants, so slot locking can be exercised without casting
     * a domain at anybody.
     *
     * <p>Matching runs on the engine's interned tag indexes: the authored spellings become an
     * {@link Tags} IntSet once here, and each slot is tested with {@code containsAny}
     * against its program's native {@code tagSet} — no string comparison per slot.
     *
     * <p>With no --tags/--ids it reports the current grants and which slots they hold, which is
     * the thing you actually want to look at while testing.
     */
    public static class LockCommand extends AbstractPlayerCommand
    {
        private final DefaultArg<String> tagsArg = this.withDefaultArg("tags",
            "Comma-separated tags to lock. \"Key:Value\" (or Key=Value) matches the composite an asset's "
                + "Tags block expands to (Ability:Technique); a bare word matches the value alone "
                + "(Technique). CASE-SENSITIVE.", ArgTypes.STRING, "", "none");
        private final DefaultArg<String> idsArg = this.withDefaultArg("ids",
            "Comma-separated exact ability ids to lock; OR-ed with --tags", ArgTypes.STRING, "", "none");
        private final DefaultArg<String> unlessArg = this.withDefaultArg("unless",
            "Comma-separated tags that EXEMPT an ability from this lock", ArgTypes.STRING, "", "none");
        private final DefaultArg<String> sourceArg = this.withDefaultArg("source",
            "Grant key — one grant per source, so re-running the same source replaces rather than stacks",
            ArgTypes.STRING, "test", "test");
        private final DefaultArg<Boolean> removeArg = this.withDefaultArg("remove",
            "Lift the grant held under --source instead of adding one", ArgTypes.BOOLEAN, false, "false");

        public LockCommand()
        {
            super("lock", "Lock learned abilities by tag/id (a domain's lock, without the domain); no args = status");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            if (AbilityBooks.slotCount(store, ref) == 0)
            {
                context.sendMessage(Message.raw("Nothing learned — /aaf learn all"));
                return;
            }
            String source = sourceArg.get(context);
            if (Boolean.TRUE.equals(removeArg.get(context)))
            {
                AbilityLocks locks = AbilityBooks.locks(store, ref);
                if (locks != null) locks.removeLock(source);
                context.sendMessage(Message.raw("Lifted lock '" + source + "'."));
                report(context, store, ref);
                return;
            }

            String[] tags = splitCsv(tagsArg.get(context));
            String[] ids = splitCsv(idsArg.get(context));
            String[] unless = splitCsv(unlessArg.get(context));
            if (tags.length == 0 && ids.length == 0)
            {
                report(context, store, ref);
                return;
            }
            AbilityBooks.ensureLocks(store, ref).addLock(source, Tags.of(tags), ids, Tags.of(unless));
            context.sendMessage(Message.raw("Locked under '" + source + "'"
                + (tags.length > 0 ? " tags=[" + String.join(", ", tags) + "]" : "")
                + (ids.length > 0 ? " ids=[" + String.join(", ", ids) + "]" : "")
                + (unless.length > 0 ? " unless=[" + String.join(", ", unless) + "]" : "")));
            report(context, store, ref);
        }

        /** Per-slot lock state — the readout that tells you whether the grant actually bit. */
        private static void report(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref)
        {
            int slotCount = AbilityBooks.slotCount(store, ref);
            AbilityLocks locks = AbilityBooks.locks(store, ref);
            if (locks == null || !locks.hasLocks())
            {
                context.sendMessage(Message.raw("No lock grants active; all " + slotCount + " slots free."));
                return;
            }
            StringBuilder sources = new StringBuilder();
            for (AbilityLocks.LockGrant grant : locks.grants())
            {
                if (sources.length() > 0) sources.append(", ");
                sources.append(grant.source);
            }
            context.sendMessage(Message.raw("Grants: " + sources));
            int locked = 0;
            int generation = AbilityDefinitions.generation();
            for (int slot = 0; slot < slotCount; slot++)
            {
                String abilityId = AbilityBooks.abilityId(store, ref, slot);
                AbilityProgram program = AbilityBooks.program(store, ref, slot, generation);
                if (!locks.isLocked(abilityId, program)) continue;
                locked++;
                context.sendMessage(Message.raw("  LOCKED " + abilityId
                    + " by " + String.join(", ", locks.lockSourcesFor(abilityId, program))));
            }
            context.sendMessage(Message.raw(locked + " of " + slotCount + " slots locked."));
        }

        /**
         * Splits a CSV argument and folds the friendlier {@code Key:Value} spelling to the
         * {@code Key=Value} composite the engine actually interns — so a tag can be typed without
         * a second '=' inside a {@code --tags=} argument.
         */
        private static String[] splitCsv(String raw)
        {
            if (raw == null || raw.isBlank()) return new String[0];
            String[] parts = raw.split(",");
            java.util.List<String> out = new java.util.ArrayList<>(parts.length);
            for (String part : parts)
            {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) continue;
                int colon = trimmed.indexOf(':');
                out.add(colon > 0 ? trimmed.substring(0, colon) + "=" + trimmed.substring(colon + 1) : trimmed);
            }
            return out.toArray(new String[0]);
        }
    }

    /** /aaf talent &lt;modifier&gt; — toggles a talent; variants recompile lazily (design doc 4.5). */
    public static class TalentCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> modifierArg = this.withRequiredArg("modifier", "Modifier id", ArgTypes.STRING)
            .withSuggestionOverride(new SuggestArgType("modifier", "<modifier-id>", () -> {
                var map = ModifierAsset.getAssetMap();
                return map != null ? map.getAssetMap().keySet() : java.util.List.of();
            }));
        private final DefaultArg<Integer> stacksArg = this.withDefaultArg("stacks",
            "Stackable talents: stacks to add (negative removes, 0 reports); default 1", ArgTypes.INTEGER, 1, "1");

        public TalentCommand()
        {
            super("talent", "Toggle a talent, or add/remove stacks of a Stackable one");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String modifierId = modifierArg.get(context);
            ModifierAsset modifier = ModifierAsset.getAssetMap() != null ? ModifierAsset.getAssetMap().getAsset(modifierId) : null;
            if (modifier == null) {
                context.sendMessage(Message.raw("Unknown modifier '" + modifierId + "'"));
                return;
            }
            AbilityModifiers ledger = AbilityBooks.ensureModifiers(store, ref);
            if (modifier.stackable()) {
                int stacks = stacksArg.get(context);
                if (stacks > 0) {
                    for (int i = 0; i < stacks; i++) ledger.addModifierStack(modifierId, ModifierLedger.PLAYER_SOURCE);
                } else if (stacks < 0) {
                    for (int i = 0; i < -stacks && ledger.removeModifierStack(modifierId, ModifierLedger.PLAYER_SOURCE); i++) ;
                }
                context.sendMessage(Message.raw("Talent " + modifierId + " x" + ledger.modifierStacks(modifierId)));
            } else if (ledger.learnModifier(modifierId)) {
                context.sendMessage(Message.raw("Learned talent " + modifierId));
            } else {
                ledger.unlearnModifier(modifierId);
                context.sendMessage(Message.raw("Unlearned talent " + modifierId));
            }
        }
    }

    public static class LearnCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id, or 'all'", ArgTypes.STRING)
            .withSuggestionOverride(abilityIdsOrAll());
        private final DefaultArg<Boolean> unlockedArg = this.withDefaultArg("unlocked",
            "Waive the Unlock requirements and open every gated state outright (default false — the ability is held locked until earned)",
            ArgTypes.BOOLEAN, false, "false");

        public LearnCommand()
        {
            super("learn", "Learn an ability (--unlocked=true to bypass its unlock requirements)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String abilityId = abilityArg.get(context);
            boolean bypass = Boolean.TRUE.equals(unlockedArg.get(context));
            // Route through AbilityApi so the unlock layer applies: abilities with unmet
            // one-shot requirements are held pending instead of becoming immediately usable.
            // --unlocked waives them instead, for granting a capstone without the progression.
            if (ALL.equalsIgnoreCase(abilityId)) {
                int learned = 0;
                int already = 0;
                for (String id : AbilityDefinitions.ids()) {
                    if (AbilityApi.learn(store, ref, id, 1, bypass)) {
                        learned++;
                    } else {
                        already++;
                    }
                }
                context.sendMessage(Message.raw("Learned " + learned + " abilities"
                    + (already > 0 ? " (" + already + " already known)" : "")
                    + (bypass ? " — unlock requirements waived" : "")));
                return;
            }
            if (AbilityDefinitions.get(abilityId) == null) {
                context.sendMessage(Message.raw("Unknown ability '" + abilityId + "'. Known: " + String.join(", ", AbilityDefinitions.ids())));
                return;
            }
            boolean fresh = AbilityApi.learn(store, ref, abilityId, 1, bypass);
            if (!fresh) {
                // A re-run with --unlocked is the way to open something already learned-but-locked.
                context.sendMessage(Message.raw("Already learned " + abilityId
                    + (bypass ? " — unlock requirements waived" : "")));
            } else if (AbilityApi.isUnlocked(store, ref, abilityId)) {
                context.sendMessage(Message.raw("Learned " + abilityId + (bypass ? " (unlock requirements waived)" : "")));
            } else {
                context.sendMessage(Message.raw("Learning " + abilityId + " — locked until its unlock requirements are met"
                    + " (re-run with --unlocked=true to waive them)"));
            }
        }
    }

    public static class UnlearnCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id, or 'all'", ArgTypes.STRING)
            .withSuggestionOverride(abilityIdsOrAll());

        public UnlearnCommand()
        {
            super("unlearn", "Unlearn an ability");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String abilityId = abilityArg.get(context);
            if (ALL.equalsIgnoreCase(abilityId)) {
                int slotCount = AbilityBooks.slotCount(store, ref);
                if (slotCount == 0) {
                    context.sendMessage(Message.raw("Nothing learned to unlearn."));
                    return;
                }
                // Snapshot ids first: unlearning mutates the slot table. Going
                // through AbilityApi keeps loadout slot references consistent.
                java.util.ArrayList<String> ids = new java.util.ArrayList<>(slotCount);
                for (int slot = 0; slot < slotCount; slot++) {
                    ids.add(AbilityBooks.abilityId(store, ref, slot));
                }
                int unlearned = 0;
                for (String id : ids) {
                    if (AbilityApi.unlearn(store, ref, id)) {
                        unlearned++;
                    }
                }
                context.sendMessage(Message.raw("Unlearned " + unlearned + " abilities"));
                return;
            }
            if (AbilityApi.unlearn(store, ref, abilityId)) {
                context.sendMessage(Message.raw("Unlearned " + abilityId));
            } else {
                context.sendMessage(Message.raw("Not learned: " + abilityId));
            }
        }
    }

    public static class CastCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());

        public CastCommand()
        {
            super("cast", "Cast an ability");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            store.invoke(ref, new AbilityCastRequestEvent(abilityArg.get(context), AbilityCastRequestEvent.Origin.PLAYER));
        }
    }

    public static class ListCommand extends AbstractPlayerCommand
    {
        public ListCommand()
        {
            super("list", "List loaded and learned abilities");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            context.sendMessage(Message.raw("Loaded: " + String.join(", ", AbilityDefinitions.ids())));
            int slotCount = AbilityBooks.slotCount(store, ref);
            if (slotCount == 0) {
                context.sendMessage(Message.raw("Learned: (none)"));
                return;
            }
            StringBuilder sb = new StringBuilder("Learned: ");
            for (int slot = 0; slot < slotCount; slot++) {
                if (slot > 0) {
                    sb.append(", ");
                }
                String id = AbilityBooks.abilityId(store, ref, slot);
                int level = AbilityBooks.level(store, ref, id);
                sb.append(id).append(" (lvl ").append(level);
                var program = AbilityBooks.program(store, ref, slot, AbilityDefinitions.generation());
                if (program != null && program.maxLevel > 1) {
                    if (level >= program.maxLevel) {
                        sb.append(" max");
                    } else {
                        sb.append(", xp ").append(AbilityBooks.experienceOf(store, ref, id)).append('/')
                            .append(AbilityProgression.xpForNextLevel(program, level));
                    }
                }
                sb.append(')');
            }
            context.sendMessage(Message.raw(sb.toString()));
        }
    }
}
