package me.antir.abilityframework.builtin.ability3.core.program;

import com.hypixel.hytale.logger.HytaleLogger;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import me.antir.abilityframework.builtin.ability3.core.charge.ChargeReadout;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.state.CostAction;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.asset.AIHintsDef;
import me.antir.abilityframework.builtin.ability3.data.asset.ComboDef;
import me.antir.abilityframework.builtin.ability3.data.cost.IAbilityCost;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.core.triggers.EventTrigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.OnTickIntervalTrigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.Trigger;

import java.util.Map;

/**
 * Immutable compiled flyweight (design doc 6.1). 10k entities sharing one ability share
 * one of these; per-entity state lives in AbilitySlots/Runners/ResolvedSlots.
 */
public final class AbilityProgram
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final UnlockRequirement[][] NO_STATE_UNLOCK = new UnlockRequirement[0][];

    /** Shared empty for {@link Move#chargeStepNames}, so an unnamed charge allocates nothing. */
    public static final String[] NO_STEP_NAMES = new String[0];

    public final String id;
    /** Default barrier this ability's SpawnBarrier raises when none is named (inheritable). */
    public String barrierId = "";
    /**
     * Ability fired as a one-shot when a manual cast button is pressed while this ability's
     * CHANNEL is active (the native Wielding Forks.Primary — a guard bash); "" = none. Set
     * post-construction by the compiler, like {@link #barrierId}. See
     * {@code AbilityActivator.activateFork}.
     */
    public String channelFork = "";
    /**
     * One-shot unlock requirements per state index ({@code [0]} = the base/default state), set
     * post-construction by the compiler — like {@link #barrierId}. The unlock layer reads these
     * to drive flags on AbilityStates; the cast path never touches them. An empty entry means that
     * state has no gate. See {@link #stateRequirementMask}.
     */
    public UnlockRequirement[][] stateUnlock = NO_STATE_UNLOCK;
    /** Bit i set iff state i has any unlock requirements; 0 = nothing gated (never polled). */
    public int stateRequirementMask;
    public final int maxLevel;
    /**
     * The ability's category tags — a live view of the asset's {@code AssetExtraInfo.Data}
     * expanded interned set. Internal/native (never authored), so it stays a raw IntSet; authored
     * filters ({@link Tags}) test membership against it.
     */
    public final IntSet tagSet;

    private final Action[] instructions;

    /** The main program body (the synthetic timeline move's payload source). */
    public final ActionList execute;

    /**
     * Lifecycle hooks (asset {@code OnLearn}/{@code OnUnlearn}), set post-construction by the
     * compiler like {@link #barrierId}: run once on the learner when the ability enters/leaves
     * their book, never as part of a cast. Empty when the ability declares none.
     */
    public ActionList onLearn = ActionList.EMPTY;
    public ActionList onUnlearn = ActionList.EMPTY;
    /** Level-up hooks (asset {@code Leveling.OnLevelUp}); empty = none. Compiler-set. */
    public LevelHook[] levelHooks = LevelHook.NONE;

    /**
     * RENDER-ONLY harvest of the {@code IAbilityCost} actions in the program's gate — what a
     * HUD displays as "this ability costs X". Approximate by nature (costs are dynamic) and
     * NEVER read by execution or the AI; the actions themselves run inline like any other.
     */
    public CostAction[] previewCosts = NO_PREVIEW;

    // Baked per-level seconds; converted to ticks against the casting world's TPS.
    public final ScaledFloat cooldownSeconds;
    /** Charges share the cooldown timer: one charge refills per cooldown period. */
    public final int maxCharges;
    /** Optional min gap between consecutive charge spends (per-charge global cooldown); null = spend all instantly. */
    public ScaledFloat betweenSeconds;
    /** Level-scaled charge pool (nullable = use the flat {@link #maxCharges} baseline); resolve via {@link #chargesAt}. */
    public ScaledFloat maxChargesScaled;
    /** Native charge-bank config (the persisted "combo" charge): fraction cap + idle decay for whichever ability is charging. */
    public float chargeBankMax = 1.0f;
    public float chargeBankDecay = 0.0f;
    /** Grace before the banked charge starts decaying, so a full bank is an observable state. */
    public float chargeBankHold = 0.0f;
    /** True when the ability declares a ChargeBank config — gates whether its Chargeable moves touch the shared bank. */
    public boolean hasChargeBank;
    /** Save remaining cooldown across restarts (design doc 11, per-ability opt-in). */
    public final boolean cooldownPersistent;
    /** XP to advance FROM a level to the next (Leveling.XpToNext; default 100 * level). */
    public final ScaledFloat xpToNext;
    /** Opt-in declarative XP sources (Leveling.Experience), compiled from {@code XpSourceDef}; empty = none.
     *  Set post-construction by the compiler so the positional constructor stays stable. */
    public XpSource[] xpSources = XpSource.NONE;
    /** OR of {@link #xpSources} kinds; the ExperienceSystems one-AND gate (aggregated by AbilityBooks.xpSourceMask). Compiler-set. */
    public int xpSourceMask;
    /** Stage chain, or null (design doc 12). */
    public final ComboDef combo;
    /** AI legibility block, or null (design doc 7.1). */
    public final AIHintsDef aiHints;

    public final boolean passive;
    /** Ability-level EVENT doors (sorted by kind at compile): a match activates the ability's timeline. */
    public final EventTrigger<?>[] eventTriggers;
    /** Ability-level TICK doors, paced per-slot by {@code IntervalTriggerSystem}; never event-matched. */
    public final OnTickIntervalTrigger[] tickTriggers;
    /**
     * OR of ALL trigger kinds' type bits (event and tick); gates event systems with one AND.
     * Not final: the compiler folds in move-level trigger bits after the moves are attached.
     */
    public int triggerMask;

    /**
     * One compiled XP source (Leveling.Experience entry): a kind bit, the level-scaled
     * amount (per 1.0 finalized damage for the damage kinds, flat otherwise), and the
     * construct-kind routing flag. The kinds mirror {@code TriggerFamily}' claim style but
     * stay a closed set — an XP source is a REWARD tap, not an activation door.
     */
    public static final class XpSource
    {
        public static final XpSource[] NONE = new XpSource[0];

        // Kind bits (OR'd into xpSourceMask / the entity-wide aggregate for the one-AND gate).
        public static final int CAST = 1;
        public static final int DEALT_DAMAGE = 1 << 1;
        public static final int DAMAGE_TAKEN = 1 << 2;
        public static final int KILL = 1 << 3;
        public static final int CONSTRUCT_DEALT_DAMAGE = 1 << 4;
        public static final int CONSTRUCT_KILL = 1 << 5;
        public static final int LEVEL_UP = 1 << 6;
        /** The kinds earned BY a construct (the only ones "To": "Companion" may route). */
        public static final int CONSTRUCT_KINDS = CONSTRUCT_DEALT_DAMAGE | CONSTRUCT_KILL;
        /** The per-unit kinds whose Amount scales by finalized damage (the only ones "PerHit" may flatten). */
        public static final int DAMAGE_KINDS = DEALT_DAMAGE | DAMAGE_TAKEN | CONSTRUCT_DEALT_DAMAGE;

        public final int kind;
        public final ScaledFloat amount;
        /** Construct kinds only: bank into the owner's TameData companion XP instead of ability XP. */
        public final boolean toCompanion;
        /** Archetype-mastery recipient id; empty = the XP stays on the ability. */
        public final String archetypeId;
        /** Damage kinds only: grant Amount flat per qualifying hit instead of per 1.0 damage. */
        public final boolean perHit;

        public XpSource(int kind, ScaledFloat amount, boolean toCompanion, String archetypeId, boolean perHit)
        {
            this.kind = kind;
            this.amount = amount;
            this.toCompanion = toCompanion;
            this.archetypeId = archetypeId != null ? archetypeId : "";
            this.perHit = perHit;
        }

        /** The kind bit for an authored "On" name (verbatim, like trigger types); 0 = unknown. */
        public static int kindOf(String name)
        {
            if (name == null) return 0;
            return switch (name)
            {
                case "Cast" -> CAST;
                case "DealtDamage" -> DEALT_DAMAGE;
                case "DamageTaken" -> DAMAGE_TAKEN;
                case "Kill" -> KILL;
                case "ConstructDealtDamage" -> CONSTRUCT_DEALT_DAMAGE;
                case "ConstructKill" -> CONSTRUCT_KILL;
                case "LevelUp" -> LEVEL_UP;
                default -> 0;
            };
        }
    }

    /**
     * One compiled {@code Leveling.OnLevelUp} entry: an action block plus the level gate that
     * decides whether a given gained level runs it. The gate is plain ints — resolved at
     * compile from the authored {@code At}/{@code AtLeast}/{@code AtMost} — so the level-up
     * path is int compares, never a re-parse.
     */
    public static final class LevelHook
    {
        public static final LevelHook[] NONE = new LevelHook[0];

        /** Exact levels this hook fires at; empty = any level within the bounds below. */
        public final int[] levels;
        /** Inclusive bounds; 1 / {@link Integer#MAX_VALUE} when the author set no bound. */
        public final int atLeast;
        public final int atMost;
        public final ActionList actions;

        public LevelHook(int[] levels, int atLeast, int atMost, ActionList actions)
        {
            this.levels = levels != null ? levels : new int[0];
            this.atLeast = atLeast;
            this.atMost = atMost;
            this.actions = actions != null ? actions : ActionList.EMPTY;
        }

        /** Whether this hook fires for a newly gained {@code level}. */
        public boolean matches(int level)
        {
            if (level < atLeast || level > atMost) return false;
            if (levels.length == 0) return true;
            for (int candidate : levels)
                if (candidate == level) return true;
            return false;
        }
    }

    /** A compiled named state (per-learner state machine; see ChangeStateAction). */
    public static final class State
    {
        /** The state body's payload ({@code OnExecute}); appended to the cast while in this state. */
        public final ActionList execute;
        /**
         * The state body's gate ({@code OnStart}). It runs with the payload rather than at
         * activation — a state body extends the cast in flight, it is not a second door onto
         * it — but it is held separately so the synthesized state Default MOVE, which IS a
         * door, can gate on it.
         */
        public ActionList onStart = ActionList.EMPTY;
        public final ActionList onEnter;
        public final ActionList onExit;
        /** This state's index (default/base = 0) = its bit position in AbilityStates' unlock mask. Set by the compiler. */
        public int index;
        // ---- display metadata (authored on StateDef; empty = let the UI derive one) ----
        /**
         * UI name for this state. Empty is the norm, not a bug: the mode wheels split the state's
         * camelCase identifier as a fallback, so this only has to be authored where the split
         * gets it wrong or the wanted name isn't in the identifier at all.
         */
        public String displayName = "";
        /** One-line explanation shown while the state's slice is hovered; empty = none. */
        public String description = "";
        /** Icon texture path from the custom-UI root; empty = a text-only slice. */
        public String icon = "";
        /**
         * Kept off every mode wheel: a state the ABILITY enters on its own and the player never
         * picks. Arming one by hand would put the slot into a mode whose moves assume something
         * that hasn't happened (Pull Orb's Control assumes a grabbed orb), so it is not offered.
         */
        public boolean hidden;
        // Per-state charge/cooldown overrides; null / -1 means "inherit the ability's
        // top-level values" so a state that omits them keeps the base behaviour.
        public final ScaledFloat chargeMinSeconds;
        public final ScaledFloat chargeMaxSeconds;
        public final ScaledFloat cooldownSeconds;
        public final int maxCharges;
        /** Optional min gap between consecutive spends for this state; null = inherit the ability's. */
        public ScaledFloat betweenSeconds;
        /** Level-scaled charge pool for this state (nullable = flat maxCharges). */
        public ScaledFloat maxChargesScaled;
        public final Boolean cooldownPersistent;

        public State(ActionList execute, ActionList onEnter, ActionList onExit)
        {
            this(execute, onEnter, onExit, null, null, null, -1, null);
        }

        public State(ActionList execute, ActionList onEnter, ActionList onExit, ScaledFloat chargeMinSeconds, ScaledFloat chargeMaxSeconds,
                     ScaledFloat cooldownSeconds, int maxCharges, Boolean cooldownPersistent)
        {
            this.execute = execute;
            this.onEnter = onEnter;
            this.onExit = onExit;
            this.chargeMinSeconds = chargeMinSeconds;
            this.chargeMaxSeconds = chargeMaxSeconds;
            this.cooldownSeconds = cooldownSeconds;
            this.maxCharges = maxCharges;
            this.cooldownPersistent = cooldownPersistent;
        }
    }

    /**
     * A compiled CHANNEL shape — the sustained middle of a move's timeline (a root
     * {@code Channeled} action hoists to this).
     */
    public static final class ChannelSpec
    {
        /** 0 at level = until released/stopped (the held-input shape). */
        public final ScaledFloat durationSeconds;
        public final ScaledFloat intervalSeconds;
        public final ActionList onStart;
        public final ActionList onTick;
        public final ActionList onEnd;
        public final boolean interruptible;
        /** Legacy fork: one-shot fired by any manual cast press while this channel runs. */
        public final String fork;

        public ChannelSpec(ScaledFloat durationSeconds, ScaledFloat intervalSeconds, ActionList onStart, ActionList onTick,
                           ActionList onEnd, boolean interruptible, String fork)
        {
            this.durationSeconds = durationSeconds;
            this.intervalSeconds = intervalSeconds;
            this.onStart = onStart;
            this.onTick = onTick;
            this.onEnd = onEnd;
            this.interruptible = interruptible;
            this.fork = fork != null ? fork : "";
        }
    }

    /**
     * The castable ATOM (moves-runners-dispatch design 3): costs, cooldown, conditions,
     * unlock bit, AND a full timeline plan — windup, channel, charge window, recovery.
     * EVERY ability compiles to moves internally: the plain single-program ability
     * becomes one synthetic {@link #timeline} move, combo stages become a hint-chained
     * timeline; authored {@code Moves} keep their stable indexes/unlock bits.
     */
    /** Resolves a level-scaled charge count, else the baked flat baseline (both clamped >= 1). */
    public static int chargesAt(ScaledFloat scaled, int flat, int level)
    {
        return scaled != null ? Math.max(1, Math.round(scaled.get(level))) : Math.max(1, flat);
    }

    public static final class Move
    {
        public final String name;
        /**
         * Authored: position in {@link #moves} (the per-move cooldown timer index).
         * Synthetic: position in {@link #timeline} (the combo stage number).
         */
        public int index;
        /** This move's bit in AbilityStates' unlock mask (>= {@link #moveUnlockBase}). Set by the compiler. */
        public int unlockIndex;
        /** Index into {@link #moveBinds} of the Slot this move declares, or -1 (override-only). */
        public int bindIndex = -1;
        /** Compiler-synthesized (the legacy program / a combo stage), never authored. */
        public boolean synthetic;
        /** The PAYLOAD (authored {@code OnExecute}), run by the timeline once the gate passes. */
        public final ActionList execute;
        /**
         * The GATE (authored {@code OnStart}): pure guards and cost checks, run at activation
         * before any charge spend, cooldown arming or windup. Ends with the hoisted
         * {@code Chargeable}/{@code Channeled} marker when the move declares one — those are
         * transparent at runtime, they only describe the shape of the cast. The compiler's
         * purity check guarantees every action here is side-effect-free, so the AI and the
         * press-time probe can run it read-only.
         */
        public ActionList onStart = ActionList.EMPTY;
        /** Never null; 0 = no cooldown. */
        public final ScaledFloat cooldownSeconds;
        /** Charge/ammo pool size; 1 = plain cooldown. Set post-construction by the compiler. */
        public int maxCharges = 1;
        /** Level-scaled charge pool (nullable = flat maxCharges); resolve via {@link AbilityProgram#chargesAt}. */
        public ScaledFloat maxChargesScaled;
        /** Optional min gap between consecutive spends (per-charge global cooldown); null = spend all instantly. */
        public ScaledFloat betweenSeconds;
        /** Native charge-bank mode (persisted "combo" charge, gated by {@link #hasChargeBank}): true = USE (spend on success), false = BUILD (bank + keep). */
        public boolean chargeBankConsume = true;
        /** Move-level failure handler (authored OnFail): runs when a Require aborts the payload; EMPTY = none. */
        public ActionList onFail = ActionList.EMPTY;
        /**
         * The SPLIT costs (gate {@code Cost} actions carrying {@code When: OnExecute}): checked
         * with the rest of the gate at activation, spent — re-checked atomically — the moment the
         * payload runs, so a cast that never gets there (an interrupted wind-up, a released
         * charge under its minimum) is never charged for it.
         */
        public IAbilityCost[] deferredCosts = NO_COSTS;
        /** Nullable = no recovery (the flat RecoverySeconds key). */
        public ScaledFloat recoverySeconds;

        // ---- timeline plan (set post-construction by the compiler) ----
        /**
         * The lowered SEGMENT plan (cast-lifecycle-refactor step 4) — what a live cast walks.
         * Derived by {@link Segments#lower} from the authored keys below, which stay exactly
         * where they were: this is the runtime shape, they are the authoring shape.
         */
        public Segment[] segments = Segment.EMPTY_ARRAY;
        /**
         * The root {@code Chargeable} lowered (null = this move declares no hold). Held here as
         * well as on its segment so the doors that still resolve a charge outside the cast — the
         * ability-level {@code activate} path — share one copy of the maths.
         */
        public ChargeSpec charge;
        /** Nullable = no wind-up. */
        public ScaledFloat windupSeconds;
        public ActionList onWindupStart = ActionList.EMPTY;
        public boolean windupInterruptible = true;
        /** Nullable = no channel. */
        public ChannelSpec channel;
        /** Nullable = not chargeable. Hoisted to slot metadata for client injection (design 4.4). */
        public ScaledFloat chargeMinSeconds;
        public ScaledFloat chargeMaxSeconds;
        /** Authored charge tiers in seconds (root Chargeable Thresholds), or null = [max]. */
        public float[] chargeThresholds;
        /** Display name per charge tier (root Chargeable StepNames); may be shorter than the tiers. Never null. */
        public String[] chargeStepNames = NO_STEP_NAMES;
        /** What a charge readout should show for this move's hold (root Chargeable Readout). Never null. */
        public ChargeReadout chargeReadout = ChargeReadout.NONE;
        /** Banked-charge boost (root Chargeable BoostVar): var units add to the fraction at activation; null = none. */
        public int chargeBoostVarKey = -1;
        public ScaledFloat chargeBoostPerUnit;
        /** Live per-threshold list (root Chargeable OnTier), fired while the input is held; EMPTY = none. */
        public ActionList chargeOnTier = ActionList.EMPTY;
        /** Root Chargeable CastAtFull: the hold auto-casts the move when it reaches MaxSeconds (never waits for release). */
        public boolean chargeCastAtFull;
        /** True: cooldown/charges ride the ability's slot charge model (synthetic moves); false: per-move ready tick. */
        public boolean usesSlotCharges;
        /** True: payload also runs the slot's current state Execute (the legacy stateful cast). */
        public boolean runStateExecute;

        /** State-variant bits that must ALL be set to resolve (design 6.1); 0 = always. */
        public int variantMask;

        /**
         * Which ability STATES this move belongs to — bit i = state i; {@code 0} = SHARED, i.e.
         * declared at the ability's top level and live in every state.
         *
         * <p>The per-slot counterpart of {@link #variantMask}, and the reason the two are separate:
         * a variant is computed per ENTITY (movement bits, flags, markers), while state lives per
         * BOOK SLOT — which is exactly the context {@code resolveMoveAtBind} has and the variant
         * layer does not. States pick the move SET; variants steer WITHIN it, so a state move can
         * still carry sneak/airborne variants without the two multiplying into state explosion.
         */
        public int stateMask;

        /**
         * Authored EVENT doors on this move (everything but {@link Trigger.Binding} doors,
         * which fold into bindIndex/variantMask and never survive compile, and tick doors,
         * which live in {@link #tickTriggers}). Each dispatch system that matches one casts
         * THIS move via {@code castMove(..., Door.TRIGGER)} — the full gate/cost/cooldown
         * path, so a failing gate runs the move's OnFail. Null = none.
         */
        public EventTrigger<?>[] eventTriggers;
        /** Authored TICK doors on this move, paced independently per move. Null = none. */
        public OnTickIntervalTrigger[] tickTriggers;
        /** OR of this move's event AND tick doors' type bits; 0 = none. */
        public int triggerMask;

        // ---- concurrency (design 5; interned at link, ints only at runtime) ----
        /** Exclusion, and nothing else — {@link Lanes#NONE} (the default) coexists with everything. */
        public int lane = Lanes.NONE;
        public int band = Lanes.BAND_DEFAULT;
        /** Own-lane occupancy policy: RunnerOps.POLICY_REJECT | POLICY_REPLACE. */
        public byte lanePolicy;
        /**
         * Authored {@code Buffer.Seconds}: how long a press rejected for a busy lane WAITS for the
         * blocker to end instead of being dropped. Null = never buffer, which is the default and
         * what every move did before the key existed.
         */
        public ScaledFloat bufferSeconds;

        // ---- combo hint chain (design 6.3): written on cast, read at press ----
        /** Timeline index the next press within the window chains to, or -1. */
        public int nextMoveIndex = -1;
        /** Nullable when {@link #nextMoveIndex} is -1. */
        public ScaledFloat nextWindowSeconds;

        public Move(String name, ActionList execute, ScaledFloat cooldownSeconds, ScaledFloat recoverySeconds)
        {
            this.name = name;
            this.execute = execute;
            this.cooldownSeconds = cooldownSeconds;
            this.recoverySeconds = recoverySeconds;
        }

        /** Runs the gate ({@code OnStart} — pure guards and cost checks); aborts set ctx.result. */
        public void runGate(AbilityContext ctx)
        {
            onStart.run(ctx);
        }

        /** Whether casting this move suspends at all (windup/channel/recovery) — one-shots skip runners entirely. */
        public boolean suspends(int level)
        {
            if (channel != null) return true;
            if (windupSeconds != null && windupSeconds.get(level) > 0.0f) return true;
            return recoverySeconds != null && recoverySeconds.get(level) > 0.0f;
        }
    }

    private static final IAbilityCost[] NO_COSTS = new IAbilityCost[0];

    private static final Move[] NO_MOVES = new Move[0];
    private static final String[] NO_BINDS = new String[0];

    /** Compiled moves in declaration order (= same-slot dispatch priority); set post-construction by the compiler. */
    public Move[] moves = NO_MOVES;
    /**
     * The synthetic default program as move atoms (moves-runners-dispatch design 3):
     * [0] = the plain cast; a Combo compiles to N hint-chained stages. Always at least
     * one entry. These never occupy {@link #moves} so authored move indexes and unlock
     * bits stay save-stable.
     */
    public Move[] timeline = NO_MOVES;
    /** Distinct authored Slot names in first-appearance order; a move bar's overrides index by this. */
    public String[] moveBinds = NO_BINDS;
    /**
     * {@link #moveBinds} interned to SlotRegistry ordinals (same order) — the press path
     * matches slots as one int compare, never a string. Set post-construction.
     */
    public int[] bindOrdinals = NO_ORDINALS;
    /** First move unlock bit in AbilityStates' unlock mask (state bits, then move bits). */
    public int moveUnlockBase;

    private static final int[] NO_ORDINALS = new int[0];

    public boolean hasMoves() {
        return moves.length > 0;
    }

    /**
     * Decodes a runner's move reference: authored moves store their index directly,
     * timeline moves (index = stage, synthetic) store {@code -(stage + 1)}. Null when
     * the program was hot-reloaded into a different shape (callers drop the runner).
     */
    public Move moveRef(int encoded)
    {
        if (encoded >= 0) return encoded < moves.length ? moves[encoded] : null;
        int stage = -encoded - 1;
        return stage < timeline.length ? timeline[stage] : null;
    }

    /** The encoding for {@link #moveRef}. */
    public static int encodeMoveRef(Move move) {
        return move.synthetic ? -move.index - 1 : move.index;
    }

    /** The compiled move, or null. Names match verbatim (case-sensitive). */
    public Move move(String name)
    {
        for (Move move : moves)
            if (move.name.equals(name)) return move;
        return null;
    }

    /**
     * The move of this name that is dispatchable in {@code stateBit}, preferring a state-scoped one
     * over a shared one — the lookup a NAME needs once states can shadow.
     *
     * <p>"Default" is the case that forces it: an ability and each of its states may all declare
     * one, and the plain {@link #move(String)} would hand back whichever sorted first regardless of
     * the mode the slot is actually in. Two stances owning a same-named move is legal by design, so
     * resolving a name without the state is resolving it wrong.
     */
    public Move move(String name, int stateBit)
    {
        Move shared = null;
        for (Move move : moves)
        {
            if (!move.name.equals(name)) continue;
            if (move.stateMask != 0)
            {
                if ((move.stateMask & stateBit) != 0) return move; // the entered state's own wins
            }
            else if (shared == null) shared = move;
        }
        return shared;
    }

    /** Index into {@link #moveBinds} for a slot name, or -1. Verbatim match; link/setup paths only. */
    public int bindIndex(String slotName)
    {
        for (int i = 0; i < moveBinds.length; i++)
            if (moveBinds[i].equals(slotName)) return i;
        return -1;
    }

    /** Index into {@link #moveBinds} for an interned slot ordinal, or -1 — the press path. */
    public int bindIndexForOrdinal(int ordinal)
    {
        if (ordinal < 0) return -1;
        for (int i = 0; i < bindOrdinals.length; i++)
            if (bindOrdinals[i] == ordinal) return i;
        return -1;
    }

    private final java.util.Map<String, State> states;
    public final String defaultStateName;

    private static final CostAction[] NO_PREVIEW = new CostAction[0];

    public AbilityProgram(String id, int maxLevel, IntSet tagSet, Action[] instructions, ActionList execute,
                          ScaledFloat cooldownSeconds, int maxCharges, boolean cooldownPersistent, boolean passive,
                          EventTrigger<?>[] eventTriggers, OnTickIntervalTrigger[] tickTriggers,
                          Map<String, State> states, String defaultStateName, ScaledFloat xpToNext, ComboDef combo, AIHintsDef aiHints)
    {
        this.id = id;
        this.maxLevel = maxLevel;
        this.tagSet = tagSet != null ? tagSet : IntSets.EMPTY_SET;
        this.instructions = instructions;
        this.execute = execute;
        this.cooldownSeconds = cooldownSeconds;
        this.maxCharges = Math.max(1, maxCharges);
        this.cooldownPersistent = cooldownPersistent;
        this.xpToNext = xpToNext;
        this.combo = combo;
        this.aiHints = aiHints;
        this.passive = passive;
        this.eventTriggers = eventTriggers;
        this.tickTriggers = tickTriggers;
        int mask = 0;
        for (Trigger trigger : eventTriggers)
            mask |= trigger.typeBit();
        for (Trigger trigger : tickTriggers)
            mask |= trigger.typeBit();

        this.triggerMask = mask;
        this.states = states;
        this.defaultStateName = defaultStateName;
    }

    /** The compiled state, or null. Names match verbatim (case-sensitive). */
    public State state(String name) {
        return name == null || name.isEmpty() ? null : states.get(name);
    }

    /** The state's index (its bit in AbilityStates' unlock mask); 0 for the default/unknown/stateless. */
    public int stateIndex(String name)
    {
        State state = state(name);
        return state != null ? state.index : 0;
    }

    public boolean hasStates() {
        return !states.isEmpty();
    }

    /** State names in declaration order (the first is the default); empty for a stateless ability. */
    public java.util.Set<String> stateNames() {
        return states.keySet();
    }

    /**
     * True when ANY move is scoped to a state, i.e. some {@code Moves} block sits under a
     * {@code States} entry. Set post-construction by the compiler.
     *
     * <p>Exists purely so the press path can skip the state lookup entirely for the abilities
     * that don't use the feature — which is nearly all of them.
     */
    public boolean hasStateMoves;

    /**
     * The state bit to match {@link Move#stateMask} against for a slot sitting in {@code stateName},
     * or {@code 0} when this program scopes no moves (every move then matches by definition).
     */
    public int stateBit(String stateName) {
        return hasStateMoves ? 1 << stateIndex(stateName) : 0;
    }

    /** Whether a move is live in the state {@link #stateBit} resolved; shared moves (mask 0) always are. */
    public static boolean inState(Move move, int stateBit) {
        return move.stateMask == 0 || (move.stateMask & stateBit) != 0;
    }

    /**
     * Executes one instruction range. The only dispatch loop in the framework.
     *
     * <p>A throwing action is CONTAINED here rather than allowed to escape into the world
     * tick: the payload aborts with {@link FailReason#ACTION_ERROR}, the exception rides out
     * on the fizzle event, and the rest of the tick — every other entity's casts, the systems
     * scheduled after this one — survives. One bad content edit should cost one cast, not the
     * world thread.
     *
     * <p>The try wraps the whole loop, not each instruction, so the happy path keeps a bare
     * dispatch loop; {@code i} is hoisted only so the handler can name the failing pc.
     */
    public void run(int pc, int len, AbilityContext ctx)
    {
        int i = 0;
        try
        {
            for (; i < len; i++)
            {
                instructions[pc + i].execute(ctx);
                // A Require action aborts the rest of this list; the flag propagates up through
                // every enclosing run() so nothing after the failure point executes.
                if (ctx.result != CastResult.OK)
                    return;
            }
        }
        catch (Throwable t)
        {
            Action failed = pc + i < instructions.length ? instructions[pc + i] : null;
            String where = id + "@" + (pc + i) + (failed != null ? " (" + failed.getClass().getSimpleName() + ")" : "");
            ctx.fail(CastResult.FAILED, FailReason.ACTION_ERROR, where, t);
            LOGGER.at(java.util.logging.Level.SEVERE).withCause(t).log("ability action threw, cast aborted: %s", where);
        }
    }

    public int instructionCount() {
        return instructions.length;
    }

    /**
     * One compiled instruction by flat pc. The channel-restore pass walks this to find the
     * {@code ChannelAction} a saved record names — the program is the only place that mapping
     * exists, and addressing it by (lane, ordinal) rather than by raw pc keeps a saved stance
     * valid when the ability's JSON gains an action ahead of the channel.
     */
    public Action instruction(int pc) {
        return pc >= 0 && pc < instructions.length ? instructions[pc] : null;
    }
}
