package me.antir.abilityframework.builtin.ability3.core.runner;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.cast.DependencyAnchor;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;

/**
 * A live, resumable action-program instance on an entity (moves-runners-dispatch design
 * 4.1) — what ActiveCast, the phase channel, and the combo window used to be. Pooled;
 * the capture record (design 4.3 RunnerCtx) is folded straight into this object so a
 * suspension costs ONE pooled acquire, not two.
 *
 * <p>Capture rules (design 4.3): caster/source/charge fraction cross the suspension;
 * RNG re-derives from (castId, wake tick) — never captured; expression temporaries do
 * not cross (anything a continuation needs flows through params or AbilityData). Targets
 * are NOT captured here — delayed per-target work stays on the wheel (ForEachTarget
 * Stagger / Volley), where each op holds its one Ref and validates on fire.
 */
public final class Runner implements DependencyAnchor
{
    /** {@code flags} bit: damage while live interrupts this runner (design 6.4 heritage). */
    public static final byte FLAG_INTERRUPTIBLE = 1;
    /** {@code flags} bit: victim-side runner installed by another entity's cast (Channel On: Target). */
    public static final byte FLAG_FOREIGN = 2;
    /** {@code flags} bit: set while the runner is being torn down — re-entrant stops are no-ops. */
    public static final byte FLAG_ENDING = 4;
    /** {@code flags} bit: held-input cast — a Duration-0 channel runs until release (HELD door). */
    public static final byte FLAG_HELD = 8;
    /**
     * {@code flags} bit: end as ABANDON (no driver callbacks) when {@code endTick}
     * fires — set by EndCast(Complete:false) from inside the runner's own wake, where an
     * immediate teardown would release the object mid-execution.
     */
    public static final byte FLAG_ABANDON = 16;
    /**
     * {@code flags} bit: this runner was REBUILT from a saved {@code ActiveChannels} record on
     * load rather than raised by a press. Set for the runner's whole life and surfaced to every
     * wake context as {@code AbilityContext.restored} (see the {@code Restored} guard), so
     * {@code OnTick} and {@code OnEnd} can tell that the stance predates this session.
     */
    public static final byte FLAG_RESTORED = 32;

    // {@code kind} values — debug/inspect surfaces and cheap driver-shape queries. The cast
    // extraction took KIND_TIMELINE with it: a move timeline is a CastState entry now, and
    // what is left here is what runners were originally for.
    public static final byte KIND_CHANNEL = 1;
    public static final byte KIND_HOLDER = 2;
    public static final byte KIND_WINDUP = 3;

    /** Owner-scoped id, monotonic, never reused — handles self-heal on one int compare. */
    public int id;
    public byte kind = KIND_CHANNEL;
    public int lane = Lanes.NONE;
    public int band = Lanes.BAND_DEFAULT;
    public byte flags;
    public RunnerDriver driver;

    // ---- capture record (pooled; see class doc) ----
    /** Attribution: who cast this. For victim-side runners this is the GRABBER, not the owner. */
    public Ref<EntityStore> caster;
    /** Spatial anchor at capture (a construct for construct-driven lists); falls back to owner. */
    public Ref<EntityStore> self;
    public AbilityProgram program;
    /** The move within {@link #program} this runner belongs to (cooldown/feedback surfaces). */
    public int moveIndex;
    /** Caster's book slot; -1 for slotless (forced/unlearned) casts. */
    public int slot = -1;
    public int level = 1;
    public long castId;
    public float chargeFraction = 1.0f;
    /** Completed stepped-charge Thresholds steps at capture (0 = none); crosses the suspension like {@link #chargeFraction}. */
    public int chargeLevel;
    public boolean fromTrigger;
    /** Target seeded by the activating door (e.g. the attacker); session-local. */
    public Ref<EntityStore> seededTarget;
    /** Input-slot ordinal the cast was pressed from; combo hints re-target it on wake. */
    public int pressOrdinal = -1;

    // ---- wake state ----
    public long startTick;
    /** Absolute end tick; {@link Long#MAX_VALUE} = until released/stopped. */
    public long endTick = Long.MAX_VALUE;
    /** Next channel pulse; {@link Long#MAX_VALUE} = never pulses. */
    public long nextPulseTick = Long.MAX_VALUE;
    public int pulseTicks;

    // ---- cross-entity cascade bookkeeping (design 7) ----
    /** Dependent runners on OTHER entities that end when this one does (lazily allocated). */
    public Ref<EntityStore>[] depEntity;
    public int[] depRunner;
    public int depCount;

    private static final int[] EMPTY = new int[0];

    public boolean isInterruptible() {
        return (flags & FLAG_INTERRUPTIBLE) != 0;
    }

    @Override
    public boolean isEnding() {
        return (flags & FLAG_ENDING) != 0;
    }

    /** Whether this runner was rebuilt from a saved record rather than raised by a press. */
    public boolean isRestored() {
        return (flags & FLAG_RESTORED) != 0;
    }

    /** Registers a dependent runner on another entity (the victim's Held channel). */
    @Override
    @SuppressWarnings("unchecked")
    public void addDependent(Ref<EntityStore> entity, int runnerId)
    {
        if (depEntity == null)
        {
            depEntity = new Ref[2];
            depRunner = new int[2];
        }
        else if (depCount == depEntity.length)
        {
            depEntity = java.util.Arrays.copyOf(depEntity, depCount * 2);
            depRunner = java.util.Arrays.copyOf(depRunner, depCount * 2);
        }
        depEntity[depCount] = entity;
        depRunner[depCount] = runnerId;
        depCount++;
    }

    /** Pool reset — every field back to its resting value. */
    public void reset()
    {
        id = 0;
        kind = KIND_CHANNEL;
        lane = Lanes.NONE;
        band = Lanes.BAND_DEFAULT;
        flags = 0;
        driver = null;
        caster = null;
        self = null;
        program = null;
        moveIndex = 0;
        slot = -1;
        level = 1;
        castId = 0L;
        chargeFraction = 1.0f;
        chargeLevel = 0;
        fromTrigger = false;
        seededTarget = null;
        pressOrdinal = -1;
        startTick = 0L;
        endTick = Long.MAX_VALUE;
        nextPulseTick = Long.MAX_VALUE;
        pulseTicks = 0;
        if (depEntity != null) java.util.Arrays.fill(depEntity, 0, depCount, null);
        depCount = 0;
    }

    /** Deep copy for component cloning (engine snapshot paths). */
    public Runner copy()
    {
        Runner copy = new Runner();
        copy.id = id;
        copy.kind = kind;
        copy.lane = lane;
        copy.band = band;
        copy.flags = flags;
        copy.driver = driver;
        copy.caster = caster;
        copy.self = self;
        copy.program = program;
        copy.moveIndex = moveIndex;
        copy.slot = slot;
        copy.level = level;
        copy.castId = castId;
        copy.chargeFraction = chargeFraction;
        copy.chargeLevel = chargeLevel;
        copy.fromTrigger = fromTrigger;
        copy.seededTarget = seededTarget;
        copy.pressOrdinal = pressOrdinal;
        copy.startTick = startTick;
        copy.endTick = endTick;
        copy.nextPulseTick = nextPulseTick;
        copy.pulseTicks = pulseTicks;
        if (depCount > 0)
        {
            copy.depEntity = java.util.Arrays.copyOf(depEntity, depCount);
            copy.depRunner = java.util.Arrays.copyOf(depRunner, depCount);
            copy.depCount = depCount;
        }
        return copy;
    }
}
