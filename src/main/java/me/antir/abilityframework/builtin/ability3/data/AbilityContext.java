package me.antir.abilityframework.builtin.ability3.data;

import me.antir.abilityframework.data.XorShiftRandom;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.EntityReachPolicy;
import me.antir.abilityframework.builtin.ability3.component.ResolvedSlots;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.cast.DependencyAnchor;
import me.antir.abilityframework.builtin.ability3.core.query.EntityReach;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import org.joml.Vector3d;
import org.joml.Vector4d;

/**
 * Pooled execution context (design doc 6.2). One per in-flight cast; reset, never
 * reallocated. All writes funnel through the command buffer.
 */
public final class AbilityContext
{
    public static final int MAX_TARGETS = 64;

    public Store<EntityStore> store;
    public CommandBuffer<EntityStore> commandBuffer;
    public Ref<EntityStore> caster;
    /**
     * The entity actions are spatially anchored to. Equals the caster for plain casts;
     * construct-driven lists (projectile lifecycle, Area hooks, reservoir thresholds)
     * point it at the construct so block ops/impulses center correctly while damage
     * still attributes to the caster.
     */
    public Ref<EntityStore> self;
    public AbilityProgram program;
    public World world;
    public int level = 1;
    /** ability slot of the running ability on the caster; -1 when not slot-bound. */
    public int slot = -1;
    /** AbilityProgram.moves index of the running move (castMove path); -1 for timeline/inline casts. */
    public int moveIndex = -1;
    public long castId;
    /**
     * The caster's ResolvedSlots created (or fetched) during this Execute, cached so the
     * several writes of one move (Grab overrides two slots) share a single instance.
     * Command-buffer adds are invisible to {@code getComponent} until consumed, so without
     * this each action would queue its own add and the second consume would throw
     * "already contains component type". Null until the first write touches it.
     */
    public ResolvedSlots resolvedSlots;
    /**
     * The input-slot ordinal this cast was pressed from (SlotRegistry), or -1. Combo
     * next-hints write onto it; slotless doors land on SlotRegistry.FOCUS.
     */
    public int pressOrdinal = -1;
    /**
     * The live runner this execution is a wake of (channel pulse/end, windup fire), or
     * null on the inline activation path. Suspension actions anchor victim-side installs
     * to it (moves-runners-dispatch design 7).
     */
    public Runner runner;
    /**
     * The live CAST this execution is a wake of (a segment's OnStart/OnTick/OnEnd, the payload),
     * or null outside one. The cast-side twin of {@link #runner}: exactly one of the two is ever
     * set, and which one says which container the work lives in.
     */
    public Cast cast;
    /**
     * The last suspension started on the CASTER during this execution — the inline-path anchor:
     * a Grab program starts its Grip channel first, then the victim-side Held install two actions
     * later hangs off it. Typed as the anchor interface because either shape can be the parent
     * (the cast timeline itself, or a Channel action started beside it).
     */
    public DependencyAnchor lastStartedAnchor;
    /** clamp(heldSeconds / Charge.MaxSeconds); 1 when the ability has no Charge phase. With
     * stepped Thresholds this is instead the 0..1 progress WITHIN {@link #chargeLevel}'s step. */
    public float chargeFraction = 1.0f;
    /** Completed stepped-charge Thresholds steps (0 = none/plain analog charge); see {@link #chargeFraction}. */
    public int chargeLevel;
    /** Payload outcome: OK, or FAILED once a Require action aborts the run (the interpreter stops, OnFail runs, the charge bank is kept). */
    public CastResult result = CastResult.OK;
    /**
     * WHY {@link #result} left OK — the diagnostic axis the enum alone does not carry. Set
     * through {@link #fail}; read by the activator when it builds the {@code AbilityFizzleEvent}.
     * Survives the activator's {@code result = OK} downgrade so OnFail handlers and the
     * fizzle event still see the classified cause.
     */
    public FailReason failReason = FailReason.NONE;
    /** Free-form context for the failure (the failing action, the stat that came up short); null when unset. */
    public String failDetail;
    /** The exception behind a {@link FailReason#ACTION_ERROR}; null otherwise. */
    public Throwable failCause;
    /** True while running passive-trigger actions; lets actions avoid trigger chains. */
    public boolean fromTrigger;
    /**
     * True while running any list of a runner that was REBUILT from a saved stance on load
     * rather than raised by a press (see {@code Runner.FLAG_RESTORED}). Lets one {@code OnStart}
     * serve both cases: the durable half runs unconditionally, and anything that only makes
     * sense the first time sits behind a {@code Restored} guard.
     */
    public boolean restored;
    /**
     * Transient world anchor for self-positioned actions: when set, block/particle actions
     * center here instead of {@link #self}'s transform. A wrapper (e.g. AtRandomPoint) sets
     * it for its child actions and restores it after, so several actions share one point.
     */
    public Vector3d originOverride;
    public final XorShiftRandom rng = new XorShiftRandom();

    @SuppressWarnings("unchecked")
    public final Ref<EntityStore>[] targets = new Ref[MAX_TARGETS];
    public final Vector4d[] hitLocations = new Vector4d[MAX_TARGETS];
    public final boolean[] hasHitLocation = new boolean[MAX_TARGETS];
    /** Seconds this execution stands for, overriding the channel pulse; 0 = use the pulse. */
    public double pulseSecondsOverride;

    public int targetCount;

    public AbilityContext()
    {
        for (int i = 0; i < MAX_TARGETS; i++) {
            hitLocations[i] = new Vector4d();
        }
    }

    public void begin(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, AbilityProgram program, int level, long castId)
    {
        this.store = store;
        this.commandBuffer = commandBuffer;
        this.caster = caster;
        this.self = caster;
        this.program = program;
        this.world = store.getExternalData().getWorld();
        this.level = level;
        this.slot = -1;
        this.moveIndex = -1;
        this.castId = castId;
        this.resolvedSlots = null;
        this.pressOrdinal = -1;
        this.runner = null;
        this.cast = null;
        this.lastStartedAnchor = null;
        this.chargeFraction = 1.0f;
        this.chargeLevel = 0;
        this.result = CastResult.OK;
        this.failReason = FailReason.NONE;
        this.failDetail = null;
        this.failCause = null;
        this.fromTrigger = false;
        this.restored = false;
        this.originOverride = null;
        this.targetCount = 0;
        this.pulseSecondsOverride = 0.0;
        rng.seed(castId * 0x9E3779B97F4A7C15L ^ caster.getIndex());
    }

    /**
     * Re-derives the RNG for a runner wake so pulse N and pulse N+1 roll independently
     * (captured RNG state replays identically — the ConstructActions re-seed lesson).
     */
    public void reseedRng(long tick)
    {
        long z = tick * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 30)) * 0x94D049BB133111EBL;
        rng.seed(castId * 0x9E3779B97F4A7C15L ^ caster.getIndex() ^ z);
    }

    public void reset()
    {
        store = null;
        commandBuffer = null;
        caster = null;
        self = null;
        program = null;
        world = null;
        resolvedSlots = null;
        runner = null;
        cast = null;
        lastStartedAnchor = null;
        targetCount = 0;
        pulseSecondsOverride = 0.0;
        // Unconditional: a pooled context must not carry a previous cast's failure into the next
        // one, and holding failCause would pin a whole exception + stack trace for as long as the
        // context sits idle in the pool.
        discardFailure();
    }

    public void clearTargets()
    {
        targetCount = 0;
    }

    /** A {@link #saveTargets} snapshot — the incoming buffer of a scoped gather, restored afterwards. */
    public static final class SavedTargets
    {
        private Ref<EntityStore>[] targets;
        private Vector4d[] locations;
        private boolean[] hasLocation;
        private int count;
    }

    /**
     * Snapshots the target buffer so a scoped gather (ForEachTarget, the Query guard) can clear,
     * gather and then {@link #restoreTargets} — sibling actions still see the incoming targets.
     */
    public SavedTargets saveTargets()
    {
        SavedTargets saved = new SavedTargets();
        saved.count = targetCount;
        if (targetCount > 0)
        {
            saved.targets = java.util.Arrays.copyOf(targets, targetCount);
            saved.hasLocation = java.util.Arrays.copyOf(hasHitLocation, targetCount);
            saved.locations = new Vector4d[targetCount];
            for (int i = 0; i < targetCount; i++)
                saved.locations[i] = new Vector4d(hitLocations[i]);
        }
        return saved;
    }

    /** Restores a {@link #saveTargets} snapshot (replaces whatever the scoped gather left). */
    public void restoreTargets(SavedTargets saved)
    {
        clearTargets();
        for (int i = 0; i < saved.count; i++)
            addTarget(saved.targets[i], saved.hasLocation[i] ? saved.locations[i] : null);
    }

    /**
     * Adds a target; the hit location (if any) is copied, never aliased.
     *
     * <p>Every {@code TargetQuery} funnels through here, which makes this the one place an
     * {@link EntityReachPolicy} has to be consulted to cover
     * ForEachTarget and everything that consumes the buffer afterwards — DealDamage, ApplyEffect,
     * Knockback. A target the installed policies refuse is simply never gathered.
     */
    public boolean addTarget(Ref<EntityStore> target, Vector4d hitLocation)
    {
        if (targetCount >= MAX_TARGETS) return false;
        if (!EntityReach.allows(this, target)) return false;
        targets[targetCount] = target;
        if (hitLocation != null)
        {
            hitLocations[targetCount].set(hitLocation);
            hasHitLocation[targetCount] = true;
        }
        else
        {
            hasHitLocation[targetCount] = false;
        }
        targetCount++;
        return true;
    }

    public float scaled(ScaledFloat value) {
        return value.value(this);
    }

    /**
     * Aborts the running payload with a classified cause — the one way an action should fail.
     * The interpreter stops at this instruction, the failure propagates up through every
     * enclosing {@code run()}, and the activator turns it into an {@code AbilityFizzleEvent}.
     *
     * <p>Only the FIRST failure is classified: an outer wrapper re-failing after an inner
     * action already did would otherwise overwrite the real cause with a vaguer one.
     */
    public void fail(FailReason reason, String detail)
    {
        fail(CastResult.FAILED, reason, detail, null);
    }

    /** {@link #fail(FailReason, String)} with an explicit verdict (a Cost reports CANT_AFFORD). */
    public void fail(CastResult result, FailReason reason, String detail, Throwable cause)
    {
        if (this.result != CastResult.OK) return;   // first failure wins — see class doc
        this.result = result;
        this.failReason = reason;
        this.failDetail = detail;
        this.failCause = cause;
    }

    /**
     * Clears a recorded failure back to a healthy context — the absorb half of
     * {@link #recover}. Kept separate so the activator can downgrade {@code result} for
     * control flow while still reading the reason when it builds the fizzle event.
     *
     * <p><b>An {@link FailReason#ACTION_ERROR} is deliberately NOT clearable.</b> A thrown action
     * is a bug; {@code OnFail} and {@code Optional} exist to handle AUTHORED outcomes. Letting
     * content absorb a crash produces the worst possible failure mode — an ability that visibly
     * does nothing while confidently telling the player something false ("Maximum needs a full
     * focus (3/3)") — or, under an {@code Optional}, no symptom at all. Refusing the clear makes
     * the recovery block no-op instead, so the only account of what happened is the accurate one:
     * the SEVERE log and the {@code AbilityFizzleEvent} carrying the throwable, both already
     * emitted by then. Use {@link #discardFailure} for the pool reset, which must clear anything.
     */
    public void clearFailure()
    {
        if (failReason == FailReason.ACTION_ERROR) return;
        discardFailure();
    }

    /**
     * Unconditional clear, including {@link FailReason#ACTION_ERROR} — for the pool boundary
     * only, where the context is being handed to an unrelated cast and MUST start clean.
     * Content and control flow use {@link #clearFailure}.
     */
    public void discardFailure()
    {
        result = CastResult.OK;
        failReason = FailReason.NONE;
        failDetail = null;
        failCause = null;
    }

    /**
     * The absorb-and-recover boundary shared by Optional and the inline {@code OnFail} wrapper:
     * if the block just run failed, downgrade the failure (result back to OK) and run
     * {@code onFail} as the recovery — whose own failure is left to propagate.
     *
     * <p>An {@link FailReason#ACTION_ERROR} passes straight through unabsorbed: {@link #clearFailure}
     * refuses it, so {@code onFail} runs against a still-failed context and its actions no-op.
     * Content recovers from rejections, not from bugs.
     */
    public void recover(ActionList onFail)
    {
        if (result != CastResult.OK)
        {
            clearFailure();
            onFail.run(this);
        }
    }

    /**
     * Crash-safe get-or-create: the one native way an action should attach-or-fetch a component.
     * Returns the committed component, or the same pending instance any earlier writer created
     * this tick, or a freshly added one — so two constructs writing the same component to the
     * same entity in one tick merge onto a single instance instead of double-adding and killing
     * the world thread. Prefer this over {@code commandBuffer.getComponent(...); if (null)
     * commandBuffer.addComponent(...)} everywhere. See {@link PendingComponents}.
     */
    public <T extends Component<EntityStore>> T ensureComponent(Ref<EntityStore> ref, ComponentType<EntityStore, T> type)
    {
        return store.getResource(PendingComponents.getResourceType()).ensure(commandBuffer, ref, type, tick());
    }

    public long tick() {
        return world.getTick();
    }

    public int tps() {
        return world.getTps();
    }

    public int secondsToTicks(float seconds) {
        return Math.max(0, Math.round(seconds * world.getTps()));
    }

    /**
     * How many SECONDS of channel this execution represents — the surrounding channel's
     * {@code IntervalSeconds} when this is a pulse wake, one game tick otherwise.
     *
     * <p>What an action needs to convert an authored per-second rate into a per-execution step
     * without silently re-tuning itself when the channel's interval changes. Deriving it from the
     * tick rate instead is a ten-fold error at the common 0.5s interval, and a silent one: the work
     * still happens, just far slower than the JSON says.
     */
    public double pulseSeconds()
    {
        if (pulseSecondsOverride > 0.0) return pulseSecondsOverride;
        int tps = Math.max(1, world.getTps());
        int ticks = runner != null && runner.pulseTicks > 0 ? runner.pulseTicks : 1;
        return ticks / (double) tps;
    }

    /**
     * Runs {@code work} with {@link #pulseSeconds()} reporting {@code seconds} instead of the
     * channel's pulse, restoring whatever was in force afterwards.
     *
     * <p>For a scheduler that runs its children SLOWER than the channel pulses — a selector option
     * on its own cadence. Such an option is woken by a pulse but stands for the whole gap since it
     * last ran, and every rate-based action inside it (heal per second, burnout per second, cooldown
     * shift per second) must be told that or it does one pulse's worth of work at a fraction of the
     * frequency and comes out quadratically weak.
     */
    public void withPulseSeconds(double seconds, Runnable work)
    {
        double previous = pulseSecondsOverride;
        pulseSecondsOverride = seconds;
        try
        {
            work.run();
        }
        finally
        {
            pulseSecondsOverride = previous;
        }
    }

    public static boolean sameEntity(Ref<EntityStore> a, Ref<EntityStore> b) {
        return a == b || (a != null && b != null && a.getIndex() == b.getIndex() && a.getStore() == b.getStore());
    }
}
