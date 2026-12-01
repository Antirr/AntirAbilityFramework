package me.antir.abilityframework.builtin.ability.components.runtime.cast;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.MovementDirection;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.actions.resource.CooldownCost;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.query.QueryResult;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.keys.DeclaredKeys;
import me.antir.abilityframework.builtin.ability.data.keys.WindowTable;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;

/**
 * A cast in flight: which program, where in it, everything the program has built so far, and the
 * {@link #duration} clock of what it is parked on. Attached only while parked, so its presence is the
 * tick query and the "is this entity busy" filter; a cast that runs fully inline is never attached.
 * Not persisted.
 */
public final class AbilityCast implements Component<EntityStore>
{
    private static final float[] NO_DATA = new float[0];

    /** Owner-scoped, monotonic, never reused, so a stale schedule is detected with one compare. */
    public int castId;

    /**
     * What this cast is parked on. Owned, never shared: a context reads it through the cast. Its own
     * {@code castId} is what an interrupt breaks first, so a re-entrant teardown sees a stale clock.
     */
    public final Duration duration = new Duration();

    /** Held directly, so an asset reload cannot repoint a cast mid-flight. */
    @Nullable
    public Program program;

    /** Where in {@link #program} this cast is parked; resumes at {@code pc + 1}. */
    public int pc;

    public int abilityId = -1;
    public int moveIndex = -1;
    public int level = 1;
    /** Input slot that raised this cast, or -1 for a triggered or scripted one. */
    public int slot = -1;

    /**
     * The bar {@link #slot} counts against, or null for the focused bar. Needed because a
     * {@code Fallback} press can land on a bar its root does not focus; matched by equality.
     */
    @Nullable
    public String bar;

    /**
     * The physical button that raised this cast ({@code CastRequest.button()}, before tap or modifier
     * rewrites), or {@code Inputs.NONE}. Holds match on slot and button, so another button in the same
     * kit can be pressed inside a hold. {@code NONE} is matched by any button.
     */
    public int button = Inputs.NONE;

    /**
     * Movement direction at press time, as {@link MovementDirection#getValue()}; never refreshed
     * mid-cast. 0 for a cast nobody pressed.
     */
    public int direction;
    /** Whether the input that raised this is still down. */
    public boolean inputHeld;

    /**
     * Tick {@link #inputHeld} was last refreshed. A stamp that stops moving is treated as a release,
     * so a lost release edge cannot strand a hold. Only meaningful while {@link #slot} names an input.
     */
    public long heldTick;

    /**
     * Until this tick the hold stays open whatever the input says (e.g. a cursor page releasing the
     * mouse). A deadline rather than a flag so a lost un-freeze cannot strand the cast.
     */
    public transient long frozenUntil;

    /** Whether the hold ended by cancel rather than release; what {@code Release: "Cancel"} reads. */
    public boolean inputCancelled;

    public long startTick;

    /**
     * Ticks the button was already down when the cast was raised (e.g. {@code HoldToCast}), credited
     * to the first phase that parks so the hold is not charged twice. Consumed by
     * {@link #takeHoldCredit()}.
     */
    public int holdCredit;

    /**
     * Whether this cast consumes the charge it ran on (a chain followed by a payload). Judged at the
     * end: {@code AbilitySystems.finish} spends only on {@link AbilityContext#END_COMPLETE}, so a
     * fizzled cast keeps its chant.
     */
    public boolean spendCharge;

    /**
     * Whose ladder the running chain climbs ({@code "Into": "<held ref>"}), or null for the caster.
     * Resolved once on the first segment and kept for the whole chain.
     */
    @Nullable
    public Ref<EntityStore> chargeSubject;

    /** Only the first phase to park gets the credit. */
    public int takeHoldCredit()
    {
        int credit = this.holdCredit;
        this.holdCredit = 0;
        return credit;
    }

    /**
     * The movement-profile source this cast holds, or null. Lets {@code AbilitySystems.finish} lift it
     * on exits the phase cannot see (interrupt, unpaid upkeep, refusal).
     */
    @Nullable
    public String movementSource;

    // ======================== CAST-SCOPED DATA ========================
    /**
     * Composed values per declared key ({@link #base} with {@link #windows}), recomposed on write.
     * Sized once at activation and never resized, so an {@code AbilityContext} can alias it.
     */
    public float[] data = NO_DATA;
    /** What {@code Set}/{@code Add}/{@code Mult} write. Composed with {@link #windows} into {@link #data}. */
    public float[] base = NO_DATA;
    /** Per-window multiplicative contributions; shared empty until something writes one. */
    public WindowTable windows = WindowTable.EMPTY;
    /** Bumped on every data write; a TICK-staged value compares against it to know it is stale. */
    public int dataVersion;

    /** Which keys this program declares, and therefore the slot each one occupies. */
    public DeclaredKeys declaredKeys = DeclaredKeys.NONE;

    // ======================== CAST SCRATCH ========================
    /** Resolved {@code Stage.CAST} values. Sized once at activation from the program. */
    public float[] scratch = NO_DATA;
    /** The {@code ValueOverridesComponent.version} the scratch was filled at. */
    public int scratchVersion;
    public long scratchTick = Long.MIN_VALUE;

    // ======================== QUERY RESULTS ========================
    /**
     * Sweep results by key. On the cast (not the per-tick context) so a wind-up query can be consumed
     * on release. An array map (few entries); null until something queries.
     */
    @Nullable
    public Object2ObjectMap<String, QueryResult> queries;

    /** The most recent result, whatever its key; what a loop with no {@code Over} takes. */
    @Nullable
    public QueryResult lastQuery;

    @Nullable
    public QueryResult query(String key)
    {
        return this.queries == null ? null : this.queries.get(key);
    }

    /**
     * Reused candidate list for a sweep. Safe to share: a source runs to completion inside one
     * {@code Query} instruction, so only one sweep is ever in flight per cast.
     */
    @Nullable
    private ObjectArrayList<Ref<EntityStore>> candidates;

    /** Emptied and ready. */
    public ObjectArrayList<Ref<EntityStore>> candidates()
    {
        if (this.candidates == null) this.candidates = new ObjectArrayList<>();
        else this.candidates.clear();
        return this.candidates;
    }

    /** Bulk block-write scratch (packed positions and ordering histogram); grown, never shrunk. */
    @Nullable
    private long[] blockScratch;
    @Nullable
    private int[] bandScratch;

    /** At least {@code atLeast} entries; contents undefined. */
    public long[] blockScratch(int atLeast)
    {
        if (this.blockScratch == null || this.blockScratch.length < atLeast)
            this.blockScratch = new long[atLeast];
        return this.blockScratch;
    }

    /** A zeroed counter array of exactly {@code length} usable entries. */
    public int[] bandScratch(int length)
    {
        if (this.bandScratch == null || this.bandScratch.length < length)
        {
            this.bandScratch = new int[length];
            return this.bandScratch;
        }
        java.util.Arrays.fill(this.bandScratch, 0, length, 0);
        return this.bandScratch;
    }

    /**
     * Re-arms this cast for another construct beat, keeping buffers ({@link #queries}) and dropping
     * per-run state. {@link #lastQuery} is cleared so rows sharing one cast never read each other's
     * sweep.
     */
    public void reuse(long tick)
    {
        this.startTick = tick;
        // Hold credit, charge spend and charge subject belong to the first run only.
        this.holdCredit = 0;
        this.spendCharge = false;
        this.chargeSubject = null;
        this.moveIndex = 0;
        this.lastQuery = null;
        clearOwedCooldowns();
    }

    // ======================== OWED COOLDOWNS ========================
    /**
     * Cooldown rows this cast will arm when it ends. Unlike other costs a cooldown does not commit
     * where it stands, or a hold could wait out its own lockout before firing. See {@link CooldownCost}.
     * Null until something is owed.
     */
    @Nullable
    private ObjectArrayList<CooldownCost> owedCooldowns;

    /** One debt per row: reaching the same cooldown again re-prices it rather than owing it twice. */
    public void oweCooldown(@Nullable CooldownCost cost)
    {
        if (cost == null) return;

        int at = owedIndex(cost.keyId());
        if (at >= 0)
        {
            // Last reach wins, e.g. the charge tier actually reached.
            this.owedCooldowns.set(at, cost);
            return;
        }
        if (this.owedCooldowns == null) this.owedCooldowns = new ObjectArrayList<>(2);
        this.owedCooldowns.add(cost);
    }

    private int owedIndex(int keyId)
    {
        if (this.owedCooldowns == null) return -1;

        for (int i = 0; i < this.owedCooldowns.size(); i++)
        {
            if (this.owedCooldowns.get(i).keyId() == keyId) return i;
        }
        return -1;
    }

    @Nullable
    public ObjectArrayList<CooldownCost> owedCooldowns() {
        return this.owedCooldowns;
    }

    public void clearOwedCooldowns()
    {
        if (this.owedCooldowns != null) this.owedCooldowns.clear();
    }

    /** Stops a second cast slipping through the gate on a cooldown this one has not armed yet. */
    public boolean owesCooldown(int keyId) {
        return owedIndex(keyId) >= 0;
    }

    /** The owed tag row that would gate these tags, or null; {@code TagGate}'s question asked of the debt. */
    @Nullable
    public CooldownCost owedGating(@Nullable IntSet abilityTags)
    {
        if (this.owedCooldowns == null || abilityTags == null || abilityTags.isEmpty()) return null;

        for (int i = 0; i < this.owedCooldowns.size(); i++)
        {
            CooldownCost owed = this.owedCooldowns.get(i);
            if (!owed.gates().isEmpty() && owed.gates().containsAny(abilityTags)) return owed;
        }
        return null;
    }

    /** The result to fill for a key, cleared and reused across sweeps. */
    public QueryResult queryFor(String key)
    {
        if (this.queries == null) this.queries = new Object2ObjectArrayMap<>();

        QueryResult result = this.queries.get(key);
        if (result == null)
        {
            result = new QueryResult();
            this.queries.put(key, result);
        }
        else
        {
            result.clear();
        }
        this.lastQuery = result;
        return result;
    }

    public static ComponentType<EntityStore, AbilityCast> getComponentType() {
        return AbilityModule.get().getAbilityCastComponentType();
    }

    /**
     * Sizes the data slots and seeds each to its key's identity (an unwritten key composes as a
     * no-op). Activation only, never on a wake.
     */
    public void bindKeys(DeclaredKeys keys)
    {
        this.declaredKeys = keys != null ? keys : DeclaredKeys.NONE;
        int count = this.declaredKeys.count();
        if (count == 0)
        {
            this.data = NO_DATA;
            this.base = NO_DATA;
            this.windows = WindowTable.EMPTY;
            return;
        }

        this.data = new float[count];
        this.base = new float[count];
        this.windows = new WindowTable();

        for (int slot = 0; slot < count; slot++)
        {
            DataKey key = AbilityVocabulary.key(this.declaredKeys.keyIdAt(slot));
            float identity = key != null ? key.identity() : 0.0f;
            this.base[slot] = identity;
            this.data[slot] = identity;
        }
    }

    /** The composed value for a key, or its identity when this program does not declare it. */
    public float get(DataKey key)
    {
        int slot = this.declaredKeys.slotOf(key.id());
        return slot < 0 ? key.identity() : this.data[slot];
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityCast copy = new AbilityCast();
        copy.castId = this.castId;
        copy.duration.copyFrom(this.duration);
        copy.program = this.program;
        copy.pc = this.pc;
        copy.abilityId = this.abilityId;
        copy.moveIndex = this.moveIndex;
        copy.level = this.level;
        copy.slot = this.slot;
        copy.bar = this.bar;
        copy.button = this.button;
        copy.direction = this.direction;
        copy.inputHeld = this.inputHeld;
        copy.heldTick = this.heldTick;
        copy.frozenUntil = this.frozenUntil;
        copy.inputCancelled = this.inputCancelled;
        copy.startTick = this.startTick;
        copy.holdCredit = this.holdCredit;
        copy.spendCharge = this.spendCharge;
        copy.chargeSubject = this.chargeSubject;
        copy.movementSource = this.movementSource;
        copy.data = this.data.length == 0 ? NO_DATA : this.data.clone();
        copy.base = this.base.length == 0 ? NO_DATA : this.base.clone();
        copy.windows = this.windows == WindowTable.EMPTY ? WindowTable.EMPTY : this.windows.copy();
        copy.dataVersion = this.dataVersion;
        copy.declaredKeys = this.declaredKeys;
        copy.scratch = this.scratch.length == 0 ? NO_DATA : this.scratch.clone();
        copy.scratchVersion = this.scratchVersion;
        copy.scratchTick = this.scratchTick;
        // Debts are copied (costs are immutable flyweights); query results deliberately are not.
        copy.owedCooldowns = this.owedCooldowns == null ? null : new ObjectArrayList<>(this.owedCooldowns);
        return copy;
    }

    // ======================== THE CLOCK ========================
    /**
     * The clock of whatever a cast is parked on, owned by {@link AbilityCast#duration}. Nested rather
     * than folded into the cast because its {@link #castId} and {@link #startTick} mean something
     * else: the id an interrupt breaks, and when the current phase began.
     *
     * <p>Phase-agnostic: windups, delays, charge segments, channels and host parking actions all use
     * this one clock, identified only by the interned {@link #tag}. Not persisted.
     */
    public static final class Duration
    {
        // ======================== TAGS ========================
        /**
         * Names a parked instruction can carry: a charge step ({@code Maximum}) or its bundle
         * ({@code Chant}). Own id space; index 0 is reserved for untagged.
         */
        public static final Names TAGS = new Names("phase tag", 1 << 16);

        public static final int NO_TAG = 0;

        static
        {
            // Burn index 0 so a real tag can never be confused with "untagged".
            TAGS.intern("");
        }

        /** Load time only. */
        public static int tag(String name) {
            return name == null || name.isEmpty() ? NO_TAG : TAGS.intern(name);
        }

        // ======================== STATE ========================
        /** Which cast this is the clock for; a stale signal is discarded. */
        public int castId;

        /** Stamped by the runner, not the action. */
        public int tag = NO_TAG;

        public long startTick;
        /** {@link Long#MAX_VALUE} = no clock: this ends on something other than time. */
        public long endTick = Long.MAX_VALUE;
        public long nextPulseTick = Long.MAX_VALUE;
        public int pulseTicks;

        /** 0..1 through whatever the parked instruction measures; what a readout draws. */
        public float fraction;
        public boolean interruptable = true;

        /** Called by the runner before the instruction's {@code execute}, so no stale clock carries over. */
        public void restart(int castId, long now)
        {
            this.castId = castId;
            this.tag = NO_TAG;
            this.startTick = now;
            this.endTick = Long.MAX_VALUE;
            this.nextPulseTick = Long.MAX_VALUE;
            this.pulseTicks = 0;
            this.fraction = 0.0f;
            this.interruptable = true;
        }

        /** False for a hold that ends only on release. */
        public boolean hasClock() {
            return this.endTick != Long.MAX_VALUE;
        }

        /** 0..1 against the clock; 1 for a phase with no clock to measure against. */
        public float clockFraction(long now)
        {
            if (this.endTick == Long.MAX_VALUE) return 1.0f;
            long span = this.endTick - this.startTick;
            if (span <= 0L) return 1.0f;
            float f = (float) (now - this.startTick) / (float) span;
            return f < 0.0f ? 0.0f : (f > 1.0f ? 1.0f : f);
        }

        /** For {@link AbilityCast#clone()}; the cast owns its clock, so a copy fills it rather than sharing. */
        public void copyFrom(Duration other)
        {
            this.castId = other.castId;
            this.tag = other.tag;
            this.startTick = other.startTick;
            this.endTick = other.endTick;
            this.nextPulseTick = other.nextPulseTick;
            this.pulseTicks = other.pulseTicks;
            this.fraction = other.fraction;
            this.interruptable = other.interruptable;
        }
    }
}
