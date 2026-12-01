package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;
import me.antir.abilityframework.builtin.ability3.core.action.state.CostAction;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.ResolvedSlots;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.cast.CastRuntime;
import me.antir.abilityframework.builtin.ability3.core.cast.CastSource;
import me.antir.abilityframework.builtin.ability3.core.program.Segment;
import me.antir.abilityframework.builtin.ability3.core.dispatch.ComboHints;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.core.cast.DependencyAnchor;
import me.antir.abilityframework.builtin.ability3.core.runner.ChannelRuntime;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerDriver;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerService;
import me.antir.abilityframework.builtin.ability3.data.cost.IAbilityCost;
import me.antir.abilityframework.builtin.ability3.debug.CastTrace;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * THE suspension action (moves-runners-dispatch design 4.2): installs a ticking runner
 * and returns — the enclosing program continues (spawn-child-runner model, no
 * interpreter rewrite). {@code On: Target} installs the runner on the entities in the
 * target buffer instead of the caster: the victim-side Held/Thrown states stop being
 * special cases, and the install is ANCHORED to the runner that started earlier in this
 * program (a Grab's Grip channel), unwinding with it (design 7).
 *
 * <pre>
 * { "Type": "Channel", "Lane": "Grip", "Band": "ActiveState",
 *   "Duration": 0, "IntervalSeconds": 0.5,
 *   "OnStart": [...], "OnTick": [...], "OnEnd": [...], "OnComplete": [...],
 *   "Upkeep": [ { "Type": "Stat", "Stat": "Stamina", "Amount": 2 } ],
 *   "Binds": { "Primary": "Throw", "Secondary": "Drag" } }
 * </pre>
 *
 * Duration 0 = until stopped (parent cascade, StopRunners, EndCast). {@code Binds}
 * rewrites the OWNER's slot overrides while the runner lives and drops them on ANY end
 * path — the runner IS the anchor, pop does not exist (invariant 3).
 */
public class ChannelAction implements Action, CastSource, RunnerDriver
{
    private static final String[] NO_STRINGS = new String[0];
    private static final IAbilityCost[] NO_COSTS = new IAbilityCost[0];

    public static final BuilderCodec<ChannelAction> CODEC = BuilderCodec.builder(ChannelAction.class, ChannelAction::new)
        .append(new KeyedCodec<>("Lane", Codec.STRING), (a, v) -> a.laneName = v != null ? v : "", a -> a.laneName)
        .documentation("Concurrency lane on the installed entity. A lane means EXCLUSION — one runner per lane, so "
                + "a second entry evicts or is rejected — and omitting it (the default) means this channel coexists "
                + "with everything and blocks nothing. Name one for a stance that must be the only one of its kind.").add()
        .append(new KeyedCodec<>("Band", Codec.STRING), (a, v) -> a.bandName = v != null ? v : "", a -> a.bandName)
        .documentation("Priority band (named tier or integer; default Channel).").add()
        .append(new KeyedCodec<>("On", Codec.STRING), (a, v) -> a.on = v != null ? v : "", a -> a.on)
        .documentation("\"Caster\" (default) or \"Target\" — install on the target buffer's entities (the victim-side Held shape).").add()
        .append(new KeyedCodec<>("Duration", ScaledFloat.CODEC), (a, v) -> a.duration = v, a -> a.duration)
        .documentation("Seconds; 0 = until stopped (cascade/StopRunners/EndCast).").add()
        .append(new KeyedCodec<>("IntervalSeconds", ScaledFloat.CODEC), (a, v) -> a.interval = v, a -> a.interval)
        .documentation("Seconds between OnTick pulses.").add()
        .append(new KeyedCodec<>("OnStart", ActionList.CODEC), (a, v) -> a.onStart = v, a -> a.onStart).add()
        .append(new KeyedCodec<>("OnTick", ActionList.CODEC), (a, v) -> a.onTick = v, a -> a.onTick).add()
        .append(new KeyedCodec<>("OnEnd", ActionList.CODEC), (a, v) -> a.onEnd = v, a -> a.onEnd)
        .documentation("Cleanup: runs when the channel stops for ANY reason.").add()
        .append(new KeyedCodec<>("OnComplete", ActionList.CODEC), (a, v) -> a.onComplete = v, a -> a.onComplete)
        .documentation("Runs only on a NORMAL end (duration elapsed / completed), after OnEnd.").add()
        .append(new KeyedCodec<>("Upkeep", new ArrayCodec<>(AbilityRegistries.COSTS, IAbilityCost[]::new)), (a, v) -> a.upkeep = v, a -> a.upkeep)
        .documentation("LEGACY, being migrated out: per-pulse costs. Author a Cost action at the head of OnTick "
                + "instead — a pulse whose body cannot pay ends the channel exactly the same way. Compiled into "
                + "that shape at link.").add()
        .append(new KeyedCodec<>("Interruptible", Codec.BOOLEAN), (a, v) -> a.interruptible = v, a -> a.interruptible).add()
        .append(new KeyedCodec<>("LanePolicy", Codec.STRING), (a, v) -> a.lanePolicyName = v != null ? v : "", a -> a.lanePolicyName)
        .documentation("Own-lane occupancy: \"Reject\" (default) or \"Replace\".").add()
        .append(new KeyedCodec<>("Binds", new MapCodec<>(Codec.STRING, LinkedHashMap::new)), (a, v) -> a.binds = v, a -> a.binds)
        .documentation("Slot -> move overrides on the OWNER while this runner lives; dropped on any end path.").add()
        .append(new KeyedCodec<>("Persistent", Codec.BOOLEAN), (a, v) -> a.persistent = v, a -> a.persistent)
        .documentation("Survives a relog: the stance is recorded on the caster's ability components and re-installed on load. "
                + "For TOGGLES only — combat state (grips, windups, thrown) must stay session-local (design 13.5).").add()
        .append(new KeyedCodec<>("OnRestore", ActionList.CODEC), (a, v) -> a.onRestore = v, a -> a.onRestore)
        .documentation("Runs INSTEAD of OnStart when a Persistent channel is rebuilt on load. Usually empty: a logout "
                + "abandons the runner without running OnEnd, so persistent setup (AbilityData flags, entity effects) "
                + "is still standing. Declare it only for setup that does NOT persist on its own — AAF Markers "
                + "(ApplyTechnique), spawned constructs, transient components.").add()
        .build();

    private String laneName = "";
    private String bandName = "";
    private String on = "";
    private ScaledFloat duration = ScaledFloat.of(0.0f);
    private ScaledFloat interval = ScaledFloat.of(1.0f);
    private ActionList onStart = ActionList.EMPTY;
    private ActionList onRestore = ActionList.EMPTY;
    private ActionList onTick = ActionList.EMPTY;
    private ActionList onEnd = ActionList.EMPTY;
    private ActionList onComplete = ActionList.EMPTY;
    private IAbilityCost[] upkeep = NO_COSTS;
    private boolean interruptible = true;
    private String lanePolicyName = "";
    private Map<String, String> binds = Map.of();
    private boolean persistent;

    // Interned at link (ints only at runtime).
    private int lane = Lanes.NONE;
    private int band = Lanes.BAND_CHANNEL;
    private boolean onTarget;
    private byte lanePolicy = RunnerOps.POLICY_REJECT;

    // The one-segment plans a caster-side install runs. Two of them because WHICH opening list a
    // rebuild uses is part of the shape, not a branch at arm time.
    private Segment[] livePlan = Segment.EMPTY_ARRAY;
    private Segment[] restorePlan = Segment.EMPTY_ARRAY;

    // Lazy per-program bind resolution (one program owns this compiled action; variants
    // clone their own instances): after the first start, applying/clearing binds is pure
    // int writes. Benign cross-world race — idempotent same-value resolution.
    private transient AbilityProgram bindsFor;
    private transient int[] bindIndexes = new int[0];
    private transient int[] bindMoves = new int[0];

    // Same lazy-per-program shape for the restore address: which channel on this lane, within
    // this program, THIS instance is. Resolved by identity against the compiled instruction
    // list — variants hold their own clones, so identity is exact per program.
    private transient AbilityProgram ordinalFor;
    private transient int laneOrdinal;

    public ChannelAction() {}

    // ---- code-authoring fluent setters (mirror the JSON keys; link()/compile still intern) ----------
    public ChannelAction lane(String lane) { this.laneName = lane != null ? lane : ""; return this; }
    public ChannelAction band(String band) { this.bandName = band != null ? band : ""; return this; }
    public ChannelAction on(String on) { this.on = on != null ? on : ""; return this; }
    public ChannelAction duration(float seconds) { this.duration = ScaledFloat.of(seconds); return this; }
    public ChannelAction interval(float seconds) { this.interval = ScaledFloat.of(seconds); return this; }
    public ChannelAction interruptible(boolean interruptible) { this.interruptible = interruptible; return this; }
    public ChannelAction binds(Map<String, String> binds) { this.binds = binds != null ? binds : Map.of(); return this; }
    public ChannelAction onStart(Action... actions) { this.onStart = ActionList.of(actions); return this; }
    public ChannelAction onTick(Action... actions) { this.onTick = ActionList.of(actions); return this; }
    public ChannelAction onEnd(Action... actions) { this.onEnd = ActionList.of(actions); return this; }
    public ChannelAction lanePolicy(String policy) { this.lanePolicyName = policy != null ? policy : ""; return this; }
    public ChannelAction persistent(boolean persistent) { this.persistent = persistent; return this; }

    public boolean isPersistent() {
        return persistent;
    }

    /**
     * This instance's ordinal among the channels on its lane in {@code program} — the second
     * half of a saved stance's address. Almost always 0; a program that installs two channels
     * on one lane is what the number is for.
     */
    public int laneOrdinal(AbilityProgram program)
    {
        if (ordinalFor == program) return laneOrdinal;
        int ordinal = 0;
        for (int pc = 0; pc < program.instructionCount(); pc++)
        {
            Action instruction = program.instruction(pc);
            if (instruction == this) break;
            if (instruction instanceof ChannelAction other && other.lane == lane) ordinal++;
        }
        laneOrdinal = ordinal;
        ordinalFor = program;
        return ordinal;
    }

    /**
     * Finds the channel a saved record names: the {@code ordinal}-th {@code ChannelAction} on
     * {@code lane} in this program, or null when the ability's shape has changed underneath the
     * save (the channel was moved to another lane, or removed outright).
     *
     * <p>An EMPTY lane name is a real address, not a missing one: since a lane means only
     * exclusion, most channels declare none, and a persistent stance on no lane still has to be
     * findable. A non-empty name that was never interned this session matches nothing.
     */
    public static ChannelAction find(AbilityProgram program, String laneName, int ordinal)
    {
        boolean unnamed = laneName == null || laneName.isEmpty();
        int laneId = unnamed ? Lanes.NONE : Lanes.idOrNone(laneName);
        if (!unnamed && laneId == Lanes.NONE) return null;
        int seen = 0;
        for (int pc = 0; pc < program.instructionCount(); pc++)
        {
            if (!(program.instruction(pc) instanceof ChannelAction channel) || channel.lane != laneId) continue;
            if (seen++ == ordinal) return channel;
        }
        return null;
    }

    private void resolveBindsOnce(AbilityProgram program)
    {
        if (bindsFor == program) return;
        int[] indexes = new int[binds.size()];
        int[] moves = new int[binds.size()];
        int i = 0;
        for (Map.Entry<String, String> entry : binds.entrySet())
        {
            indexes[i] = program.bindIndex(entry.getKey());
            AbilityProgram.Move move = program.move(entry.getValue());
            moves[i] = move != null ? move.index : -1;
            i++;
        }
        bindIndexes = indexes;
        bindMoves = moves;
        bindsFor = program;
    }

    @Override
    public void link(LinkContext ctx)
    {
        duration.resolve(ctx, "Duration");
        duration.validateRange(ctx, "Duration", 0.0f, Float.MAX_VALUE);
        interval.resolve(ctx, "IntervalSeconds");
        interval.validateRange(ctx, "IntervalSeconds", 0.01f, Float.MAX_VALUE);
        onStart.link(ctx, "OnStart");
        onRestore.link(ctx, "OnRestore");
        // LEGACY Upkeep: folded into the head of OnTick BEFORE it links, so the costs link once,
        // as part of the action that now owns them.
        onTick.materialize(ctx, "OnTick");
        onTick = CostAction.foldUpkeep(onTick, upkeep);
        upkeep = NO_COSTS;
        onTick.link(ctx, "OnTick");
        onEnd.link(ctx, "OnEnd");
        onComplete.link(ctx, "OnComplete");
        if (!onRestore.isEmpty() && !persistent)
            ctx.error("OnRestore is only reachable on a Persistent channel — a session-local one is never rebuilt");
        lane = laneName.isEmpty() ? Lanes.NONE : Lanes.id(laneName);
        band = Lanes.parseBand(bandName, Lanes.BAND_CHANNEL);
        if (band == Integer.MIN_VALUE)
        {
            ctx.error("unknown Band \"" + bandName + "\"");
            band = Lanes.BAND_CHANNEL;
        }
        if (!on.isEmpty() && !on.equals("Caster") && !on.equals("Target")) ctx.error("unknown On \"" + on + "\" (Caster|Target)");
        onTarget = on.equals("Target");
        // A victim-side runner is anchored to the caster's runner and unwinds with it; there is
        // nothing coherent to restore it to on the victim's own book, so the combination is a
        // link error rather than a silently ignored flag.
        if (persistent && onTarget) ctx.error("Persistent channels cannot be installed On: Target — a foreign runner has no stance of its own to restore");
        if (!lanePolicyName.isEmpty() && !lanePolicyName.equals("Reject") && !lanePolicyName.equals("Replace"))
            ctx.error("LanePolicy must be Reject or Replace");
        lanePolicy = lanePolicyName.equals("Replace") ? RunnerOps.POLICY_REPLACE : RunnerOps.POLICY_REJECT;
        // endlessWhenHeld stays FALSE: on a Channel ACTION, Duration 0 means endless
        // unconditionally (there is no press to release), and the held reading only exists to
        // separate "absent" from "endless" for a move's channel segment.
        livePlan = new Segment[] {new Segment(Segment.KIND_CHANNEL, duration, interval,
            onStart, onTick, onEnd, onComplete, interruptible, false, false)};
        restorePlan = new Segment[] {new Segment(Segment.KIND_CHANNEL, duration, interval,
            onRestore, onTick, onEnd, onComplete, interruptible, false, false)};
    }

    private static int[] internLanes(String[] names)
    {
        if (names.length == 0) return new int[0];
        int[] ids = new int[names.length];
        for (int i = 0; i < names.length; i++)
            ids[i] = Lanes.id(names[i]);
        return ids;
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        onStart.compile(builder);
        onRestore.compile(builder);
        onTick.compile(builder);
        onEnd.compile(builder);
        onComplete.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (!onTarget)
        {
            install(ctx, ctx.caster, false, -1);
            return;
        }
        // Victim-side installs: one runner per buffered target, anchored to the runner
        // this program started earlier (the Grip channel) so they unwind together.
        for (int i = 0; i < ctx.targetCount; i++)
        {
            Ref<EntityStore> victim = ctx.targets[i];
            if (victim != null && victim.isValid() && !AbilityContext.sameEntity(victim, ctx.caster))
                install(ctx, victim, true, -1);
        }
    }

    /**
     * Re-installs a stance recorded in the owner's {@code AbilityStates} — the load-side half of
     * {@code Persistent}. Runs the same install as a fresh cast, so {@code OnStart} re-applies
     * the durable state (the indicator effect, the flags, the technique marker) and {@code Binds}
     * go back on: the stance is REBUILT rather than resumed, which is what makes it safe that
     * nothing but this record survived the logout. The cast that raised it is long gone, so
     * there is no gate, no entry cost and no cooldown here — the caster already paid.
     *
     * @param remainingTicks ticks left on a finite channel; 0 (or less) = endless
     */
    public void restore(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner,
                        AbilityProgram program, int level, int slot, int remainingTicks)
    {
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        try
        {
            ctx.begin(store, commandBuffer, owner, program, level, pool.nextCastId());
            ctx.slot = slot;
            ctx.fromTrigger = true;
            install(ctx, owner, false, Math.max(0, remainingTicks));
        }
        finally
        {
            pool.release(ctx);
        }
    }

    /**
     * @param restoreTicks -1 for a live cast (the declared Duration applies); otherwise the
     *                     saved remainder, with 0 meaning endless
     */
    private void install(AbilityContext ctx, Ref<EntityStore> owner, boolean foreign, int restoreTicks)
    {
        if (foreign) installForeign(ctx, owner);
        else installOnCaster(ctx, owner, restoreTicks);
    }

    /**
     * The caster-side install: a {@link Cast} carrying this action's own one-segment plan. That is
     * the whole of "a side-channel is a cast that starts already running" — arm, pulse, end and
     * interrupt are the same machine the move timeline walks, and the {@code Persistent} record is
     * the live entry rather than a ledger beside it.
     */
    private void installOnCaster(AbilityContext ctx, Ref<EntityStore> owner, int restoreTicks)
    {
        Store<EntityStore> store = ctx.store;
        RunnerService service = store.getResource(RunnerService.getResourceType());
        Cast cast = service.acquireCast();
        // OnStart runs ONCE, ever: raising the stance. A rebuild runs OnRestore instead (usually
        // nothing), because the logout left the runner standing without tearing anything down —
        // the flags and effects OnStart applied are still on the entity. Re-running it would
        // re-play the announcement, the sound and the entry particle for someone who only logged
        // in. Two plans rather than a branch at arm time: WHICH opening is part of the shape.
        cast.plan = restoreTicks < 0 ? livePlan : restorePlan;
        cast.source = this;
        cast.lane = lane;
        cast.band = band;
        cast.caster = ctx.caster;
        cast.self = ctx.self;
        cast.program = ctx.program;
        cast.moveIndex = 0;
        cast.slot = ctx.slot;
        cast.level = ctx.level;
        cast.castId = ctx.castId;
        cast.chargeFraction = ctx.chargeFraction;
        cast.chargeLevel = ctx.chargeLevel;
        cast.fromTrigger = ctx.fromTrigger;
        cast.pressOrdinal = ctx.pressOrdinal;
        cast.persistent = persistent;
        cast.restoreOrdinal = ctx.program != null ? laneOrdinal(ctx.program) : 0;
        // Set BEFORE OnStart runs: the whole point is that the opening can see it.
        if (restoreTicks >= 0) cast.flags |= Cast.FLAG_RESTORED;

        if (!CastRuntime.beginRunning(ctx, owner, cast, lanePolicy, restoreTicks))
        {
            service.release(cast);
            return;
        }
        cast.refreshSavedRemaining(ctx.tick());
        ctx.lastStartedAnchor = cast;
    }

    /** The victim-side install: still a detached {@link Runner}, which is what runners are for. */
    private void installForeign(AbilityContext ctx, Ref<EntityStore> owner)
    {
        Store<EntityStore> store = ctx.store;
        RunnerService service = store.getResource(RunnerService.getResourceType());
        Runner runner = service.acquire();
        runner.kind = Runner.KIND_CHANNEL;
        runner.driver = this;
        runner.lane = lane;
        runner.band = band;
        runner.caster = ctx.caster;
        runner.self = owner;
        runner.program = ctx.program;
        runner.moveIndex = 0;
        runner.slot = ctx.slot;
        runner.level = ctx.level;
        runner.castId = ctx.castId;
        runner.chargeFraction = ctx.chargeFraction;
        runner.chargeLevel = ctx.chargeLevel;
        runner.fromTrigger = ctx.fromTrigger;
        runner.pressOrdinal = ctx.pressOrdinal;
        runner.flags |= Runner.FLAG_FOREIGN;

        long tick = ctx.tick();
        // Read Duration/IntervalSeconds through ctx.scaled so a calculator/expression form (e.g. an
        // AbilityData Var written earlier this tick) evaluates at runtime; constant/array/@Param forms are
        // unchanged (value(ctx) falls through to the baked per-level get). Enables per-cast dynamic windows.
        ChannelRuntime.arm(runner, tick, ctx.secondsToTicks(ctx.scaled(duration)),
            ctx.secondsToTicks(ctx.scaled(interval)), interruptible);

        if (RunnerOps.tryStart(store, ctx.commandBuffer, owner, runner, lanePolicy) != RunnerOps.START_OK)
        {
            service.release(runner);
            return;
        }
        // Anchor: whatever this program execution belongs to, or started earlier — a cast
        // timeline or a sibling channel; either can be the parent a foreign install unwinds with.
        DependencyAnchor anchor = ctx.runner != null ? ctx.runner
            : ctx.cast != null ? ctx.cast : ctx.lastStartedAnchor;
        if (anchor != null && anchor != runner && !anchor.isEnding())
        {
            anchor.addDependent(owner, runner.id);
            if (CastTrace.active())
                CastTrace.log(ctx.commandBuffer, ctx.caster,
                    "installed foreign runner #" + runner.id + " lane=" + Lanes.name(lane)
                        + " on target, anchored to its parent (unwinds with it)");
        }
        // Foreign installs never carry binds (owner's slots only) and never restore, so the
        // opening list is all that is left of the caster-side ceremony.
        if (!onStart.isEmpty())
        {
            AbilityContext startCtx = RunnerOps.beginWakeContext(store, ctx.commandBuffer, owner, runner, tick);
            AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
            try
            {
                onStart.run(startCtx);
            }
            finally
            {
                pool.release(startCtx);
            }
        }
    }

    // ==================== binds (design 6.1): slot overrides owned by the entry's lifetime ====================

    private void applyBinds(AbilityContext ctx, AbilityProgram program, Ref<EntityStore> owner)
    {
        if (binds.isEmpty() || program == null || !program.hasMoves()) return;
        if (!AbilityContext.sameEntity(owner, ctx.caster)) return; // owner's slots only — foreign binds need the full contributor model
        resolveBindsOnce(program);
        ResolvedSlots slots = ComboHints.obtain(ctx);
        for (int i = 0; i < bindIndexes.length; i++)
            if (bindIndexes[i] >= 0 && bindMoves[i] >= 0) slots.setOverride(program, bindIndexes[i], bindMoves[i]);
        if (CastTrace.active())
            CastTrace.log(ctx.commandBuffer, ctx.caster, "binds applied: " + binds + " (drop on any end)");
    }

    private void clearBinds(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, AbilityProgram program)
    {
        if (binds.isEmpty() || program == null || !program.hasMoves()) return;
        if (caster == null || !caster.isValid()) return;
        ResolvedSlots slots = commandBuffer.getComponent(caster, ResolvedSlots.getComponentType());
        if (slots == null) return;
        resolveBindsOnce(program);
        for (int i = 0; i < bindIndexes.length; i++)
            if (bindIndexes[i] >= 0) slots.clearOverride(program, bindIndexes[i]);
        if (CastTrace.active())
            CastTrace.log(commandBuffer, caster, "binds dropped: " + binds.keySet());
    }

    // ==================== CastSource (caster-side) ====================

    /**
     * Binds go on between taking the lane and running the opening — the same order the install
     * always had, so an {@code OnStart} that casts through a bound slot sees the override.
     */
    @Override
    public void onCastStarted(AbilityContext ctx, Ref<EntityStore> owner, Cast cast)
    {
        // Re-applied on EVERY install including a rebuild: ResolvedSlots is transient, so unlike
        // the stance's durable state the overrides genuinely did not survive the logout.
        applyBinds(ctx, cast.program, owner);
    }

    @Override
    public void onCastEnding(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                             Ref<EntityStore> owner, Cast cast, boolean complete)
    {
        // The stance's RECORD needs no cleanup: it was never a ledger entry, it is this cast, and
        // it is about to be removed. Reaching here at all means the stance genuinely ended — the
        // one case that must not forget, an owner unloading, leaves persistent entries untouched.
        clearBinds(commandBuffer, cast.caster, cast.program);
    }

    // ==================== RunnerDriver (foreign installs only) ====================

    @Override
    public boolean complete(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, Runner runner)
    {
        runList(store, commandBuffer, owner, runner, onEnd);
        runList(store, commandBuffer, owner, runner, onComplete);
        return true;
    }

    @Override
    public void interrupt(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, Runner runner)
    {
        runList(store, commandBuffer, owner, runner, onEnd);
    }

    @Override
    public void pulse(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, Runner runner)
    {
        ChannelRuntime.pulse(store, commandBuffer, owner, runner, onTick);
    }

    private void runList(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                         Ref<EntityStore> owner, Runner runner, ActionList list)
    {
        ChannelRuntime.runList(store, commandBuffer, owner, runner, list);
    }
}
