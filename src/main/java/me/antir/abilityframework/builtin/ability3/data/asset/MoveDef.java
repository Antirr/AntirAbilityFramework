package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.protocol.InteractionType;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.triggers.InteractionTrigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.Trigger;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * One named MOVE of a multi-move ability: a self-contained sub-cast with its OWN cooldown
 * and unlock gate, dispatched through the caster's move bar rather than the ability's own
 * timeline. Distinct from States (a persistent per-learner mode that re-tunes the ONE
 * shared cast) — moves are parallel actions sharing one ability's identity, each pacing
 * itself independently (Pull Orb: Summon / Grab / Launch / Warp).
 *
 * <p>Gates are ACTIONS (action-only gate design) and the gate/payload boundary is AUTHORED:
 * self-guarding checks ({@code IAbilityCost}, {@code Flag}, {@code Query}, …) sit in
 * {@code OnStart}, which must be side-effect-free; the payload is {@code OnExecute}; an
 * {@code OnStart} abort runs {@code OnFail} and commits nothing. Timing
 * is flat keys + root actions: {@code WindupSeconds}/{@code OnWindupStart} for the
 * wind-up, a root {@code Channeled} action for the channel, a root {@code Chargeable}
 * for held-input charge, {@code RecoverySeconds} for the lockout.
 *
 * <p>{@code Slot} binds the move to a named move-bar slot ("Primary", "Secondary", ...).
 * Several moves may declare the same Slot: dispatch walks them in declaration order and
 * picks the first that is unlocked and whose {@code Variants} bits are set — dispatch
 * never evaluates guards. Same-slot context gating beyond variants is expressed as a
 * leading guard + {@code OnFail}. A move without a Slot is reachable only by a
 * SetMoveSlot override (Grab swapping Primary to Launch).
 */
public class MoveDef
{
    private static final String[] NO_STRINGS = new String[0];
    private static final Trigger[] NO_TRIGGERS = new Trigger[0];

    public static final BuilderCodec<MoveDef> CODEC = BuilderCodec.builder(MoveDef.class, MoveDef::new)
        .append(new KeyedCodec<>("Triggers", new ArrayCodec<>(AbilityRegistries.TRIGGERS, Trigger[]::new)), (d, v) -> d.triggers = v != null ? v : NO_TRIGGERS, d -> d.triggers)
        .documentation("How this move is activated. An Interaction trigger binds it to an input slot (Slot + Variants); "
                + "declaration order among same-slot moves is dispatch priority. A move with no trigger is reachable "
                + "only through a SetMoveSlot override.")
        .add()
        .append(new KeyedCodec<>("Slot", Codec.STRING), (d, v) -> d.slot = v != null ? v : "", d -> d.slot)
        .documentation("LEGACY sugar for a single Interaction trigger: the move-bar slot this move occupies by default "
                + "(\"Primary\", \"Secondary\", ...). Prefer a \"Triggers\" Interaction entry; do not set both.")
        .add()
        .append(new KeyedCodec<>("OnStart", ActionList.CODEC), (d, v) -> d.onStart = v, d -> d.onStart)
        .documentation("The GATE: pure guards and IAbilityCost checks, run at activation before any charge spend, "
                + "cooldown arming or windup. Every action here must be side-effect-free (compile-enforced) so the "
                + "AI and the press-time probe can run it read-only. A root Chargeable/Channeled marker goes at the "
                + "END of this list — it describes the shape of the cast, not work. An abort here runs OnFail and "
                + "commits nothing.")
        .add()
        .append(new KeyedCodec<>("OnExecute", ActionList.CODEC), (d, v) -> d.onExecute = v, d -> d.onExecute)
        .documentation("The PAYLOAD: runs when OnStart completes without aborting (after the wind-up/charge/channel "
                + "the markers declared).")
        .add()
        .append(new KeyedCodec<>("Execute", ActionList.CODEC), (d, v) -> d.legacyExecute = v, d -> d.legacyExecute)
        .documentation("LEGACY, being migrated out: one list whose gate/payload boundary the compiler INFERS (the "
                + "first root Chargeable/Channeled, else the end of the leading pure run). Author OnStart/OnExecute "
                + "instead — this key is normalized into that pair at compile and will be deleted.")
        .add()
        .append(new KeyedCodec<>("OnFail", ActionList.CODEC), (d, v) -> d.onFail = v, d -> d.onFail)
        .documentation("Failure handler: runs when a guard aborts this move's OnStart. The charge bank is "
                + "kept (not spent) and anything after the failure point in Execute — cost, cooldown, effects — never runs. "
                + "Same-slot fall-through chains live here (OnFail casting the next move).")
        .add()
        .append(new KeyedCodec<>("Cooldown", CooldownDef.CODEC), (d, v) -> d.cooldown = v, d -> d.cooldown)
        .documentation("This move's OWN cooldown timer, independent of the slot cooldown and of every other move.")
        .add()
        .append(new KeyedCodec<>("WindupSeconds", ScaledFloat.CODEC), (d, v) -> d.windupSeconds = v, d -> d.windupSeconds)
        .documentation("Pre-payload wind-up in seconds (0 = none); the payload runs when it completes.")
        .add()
        .append(new KeyedCodec<>("WindupInterruptible", Codec.BOOLEAN), (d, v) -> d.windupInterruptible = v, d -> d.windupInterruptible)
        .documentation("Whether damage interrupts the wind-up (default true).")
        .add()
        .append(new KeyedCodec<>("OnWindupStart", ActionList.CODEC), (d, v) -> d.onWindupStart = v, d -> d.onWindupStart)
        .documentation("Runs when the wind-up starts (telegraph VFX/anim).")
        .add()
        .append(new KeyedCodec<>("RecoverySeconds", ScaledFloat.CODEC), (d, v) -> d.recoverySeconds = v, d -> d.recoverySeconds)
        .documentation("Post-cast recovery attached after the move's Execute (0 = none).")
        .add()
        .append(new KeyedCodec<>("Buffer", BufferDef.CODEC), (d, v) -> d.buffer = v, d -> d.buffer)
        .documentation("Opt-in press buffering: a press rejected for a busy lane waits this long for the blocker "
                + "to end instead of being dropped. Absent = never buffer.")
        .add()
        .append(new KeyedCodec<>("Unlock", new ArrayCodec<>(AbilityRegistries.UNLOCK_REQUIREMENTS, UnlockRequirement[]::new)), (d, v) -> d.unlock = v, d -> d.unlock)
        .documentation("One-shot requirements to UNLOCK this move (same machinery as state unlocks; "
                + "the flag lives in AbilityStates' unlock mask past the state bits).")
        .add()
        .append(new KeyedCodec<>("Lane", Codec.STRING), (d, v) -> d.lane = v != null ? v : "", d -> d.lane)
        .documentation("Concurrency lane this move occupies while it runs. A lane means EXCLUSION and nothing "
                + "else — one runner per lane per entity, so a second entry evicts or is rejected. Omit it and the "
                + "move takes NO lane (coexists with everything), except a cast-shaped one — a move that suspends "
                + "on a wind-up, channel or recovery — which lands on \"Cast\" by default.")
        .add()
        .append(new KeyedCodec<>("Band", Codec.STRING), (d, v) -> d.band = v != null ? v : "", d -> d.band)
        .documentation("Priority band gating interruption: a named tier (Default/Item/Channel/ActiveState/External) or an integer.")
        .add()
        .append(new KeyedCodec<>("LanePolicy", Codec.STRING), (d, v) -> d.lanePolicy = v != null ? v : "", d -> d.lanePolicy)
        .documentation("Own-lane occupancy policy: \"Reject\" (default — feedback) or \"Replace\" (stop the incumbent).")
        .add()
        .append(new KeyedCodec<>("Variants", Codec.STRING_ARRAY), (d, v) -> d.variants = v != null ? v : NO_STRINGS, d -> d.variants)
        .documentation("State-variant bits that must ALL be set for this move to resolve (\"Sneaking\", \"Airborne\", ...) "
                + "— the ONLY dispatch steering beyond the slot itself, evaluated as one mask compare.")
        .add()
        .append(new KeyedCodec<>("State", Codec.STRING), (d, v) -> d.state = v != null ? v : "", d -> d.state)
        .documentation("One-entry sugar for \"States\" (which wins when both are authored).")
        .add()
        .append(new KeyedCodec<>("States", Codec.STRING_ARRAY), (d, v) -> d.states = v != null ? v : NO_STRINGS, d -> d.states)
        .documentation("Ability STATES this move belongs to. Omit and the move is SHARED — live in every state, which "
                + "for an ability with no States block means simply \"always\". Declaring the move inside a state's own "
                + "Moves block implies that state, so this key is for the cases placement cannot express: a move that "
                + "spans two of three stances, and a MODIFIER injecting into one stance (a talent's AddMoves always "
                + "lands at the ability's top level, so naming the stance here is how it gets there).")
        .add()
        .build();

    private Trigger[] triggers = NO_TRIGGERS;
    private String slot = "";
    private ActionList onStart = ActionList.EMPTY;
    private ActionList onExecute = ActionList.EMPTY;
    /** The legacy one-list form; normalized into the pair above by the compiler, then empty. */
    private ActionList legacyExecute = ActionList.EMPTY;
    private ActionList onFail = ActionList.EMPTY;
    private CooldownDef cooldown;
    private ScaledFloat windupSeconds;
    private boolean windupInterruptible = true;
    private ActionList onWindupStart = ActionList.EMPTY;
    private ScaledFloat recoverySeconds;
    private BufferDef buffer;
    private UnlockRequirement[] unlock = UnlockRequirement.EMPTY;
    private String lane = "";
    private String band = "";
    private String lanePolicy = "";
    private String[] variants = NO_STRINGS;
    private String state = "";
    private String[] states = NO_STRINGS;

    public MoveDef()
    {
    }

    /** Code-authoring: a move bound to a move-bar slot ("Primary", "Secondary", "Use", …). */
    public MoveDef(String slot)
    {
        this.slot = slot != null ? slot : "";
    }

    /** Code-authoring: scopes this move to the named ability states. */
    public MoveDef withStates(String... states)
    {
        this.states = states != null ? states : NO_STRINGS;
        return this;
    }

    // ---- code-authoring fluent setters (mirror the JSON keys; link() still validates) ----------

    public MoveDef slot(String slot) { this.slot = slot != null ? slot : ""; return this; }

    /** The move's activation triggers (an Interaction binding and/or, later, event doors). */
    public MoveDef triggers(Trigger... triggers) { this.triggers = triggers != null ? triggers : NO_TRIGGERS; return this; }

    /** Fluent: bind this move to an input slot with optional state variants (an Interaction trigger). */
    public MoveDef on(InteractionType slot, String... variants) { return triggers(new InteractionTrigger(slot, variants)); }

    /** The move's gate: pure guards and cost checks, plus any root Chargeable/Channeled marker. */
    public MoveDef onStart(Action... actions) { this.onStart = ActionList.of(actions); return this; }

    /** The move's payload, as a flat action sequence. */
    public MoveDef onExecute(Action... actions) { this.onExecute = ActionList.of(actions); return this; }

    public MoveDef onExecute(ActionList payload) { this.onExecute = payload != null ? payload : ActionList.EMPTY; return this; }

    /** LEGACY code-authoring: one list the compiler splits. Prefer {@link #onStart}/{@link #onExecute}. */
    public MoveDef execute(Action... actions) { this.legacyExecute = ActionList.of(actions); return this; }

    public MoveDef execute(ActionList execute) { this.legacyExecute = execute != null ? execute : ActionList.EMPTY; return this; }

    public MoveDef onFail(Action... actions) { this.onFail = ActionList.of(actions); return this; }

    /** Cooldown in seconds (single charge). */
    public MoveDef cooldown(float seconds) { this.cooldown = new CooldownDef(ScaledFloat.of(seconds), 0); return this; }

    public MoveDef cooldown(ScaledFloat seconds, int charges) { this.cooldown = new CooldownDef(seconds, charges); return this; }

    public MoveDef unlock(UnlockRequirement... unlock) { this.unlock = unlock != null ? unlock : UnlockRequirement.EMPTY; return this; }

    public MoveDef windup(ScaledFloat seconds) { this.windupSeconds = seconds; return this; }

    public MoveDef windupInterruptible(boolean interruptible) { this.windupInterruptible = interruptible; return this; }

    public MoveDef onWindupStart(Action... actions) { this.onWindupStart = ActionList.of(actions); return this; }

    public MoveDef recovery(ScaledFloat seconds) { this.recoverySeconds = seconds; return this; }

    public MoveDef lane(String lane) { this.lane = lane != null ? lane : ""; return this; }

    public MoveDef band(String band) { this.band = band != null ? band : ""; return this; }

    public MoveDef variants(String... variants) { this.variants = variants != null ? variants : NO_STRINGS; return this; }

    public void link(LinkContext ctx, String name)
    {
        ctx.push(name);
        onStart.link(ctx, "OnStart");
        onExecute.link(ctx, "OnExecute");
        onFail.link(ctx, "OnFail");
        // Activation triggers: the Interaction door (input slot + variants) plus any EVENT
        // triggers — each dispatch system casts the move directly when one matches
        // (castMove through Door.TRIGGER: full gate/cost/cooldown path, OnFail on a
        // failing gate, no queue-buffering, no cast announcement).
        ctx.push("Triggers");
        Trigger.Binding binding = null;
        for (int i = 0; i < triggers.length; i++)
        {
            ctx.push("[" + i + "]");
            triggers[i].linkAll(ctx);
            if (triggers[i] instanceof Trigger.Binding b)
            {
                if (binding != null) ctx.error("a move may declare only one binding (press-path) trigger");
                binding = b;
            }
            ctx.pop();
        }
        ctx.pop();
        if (binding != null && !slot.isEmpty())
            ctx.error("move sets both a legacy \"Slot\" and a binding trigger — use one");
        if (binding != null && variants.length > 0)
            ctx.error("move sets both legacy \"Variants\" and a binding trigger — put variants on the trigger");
        if (cooldown != null) cooldown.link(ctx);
        if (windupSeconds != null)
        {
            windupSeconds.resolve(ctx, "WindupSeconds");
            windupSeconds.validateRange(ctx, "WindupSeconds", 0.0f, Float.MAX_VALUE);
        }
        onWindupStart.link(ctx, "OnWindupStart");
        if (recoverySeconds != null)
        {
            recoverySeconds.resolve(ctx, "RecoverySeconds");
            recoverySeconds.validateRange(ctx, "RecoverySeconds", 0.0f, Float.MAX_VALUE);
        }
        if (buffer != null) buffer.link(ctx, "Buffer");
        ctx.push("Unlock");
        for (int i = 0; i < unlock.length; i++)
        {
            ctx.push("[" + i + "]");
            unlock[i].link(ctx);
            ctx.pop();
        }
        ctx.pop();
        // Concurrency declaration validates HERE (link time — bake runs after the error
        // gate and must never report); the compiler's bake re-parses with safe defaults.
        if (Lanes.parseBand(band, 0) == Integer.MIN_VALUE)
            ctx.error("unknown Band \"" + band + "\" (named tier or integer)");
        if (!lanePolicy.isEmpty() && !lanePolicy.equals("Reject") && !lanePolicy.equals("Replace"))
            ctx.error("unknown LanePolicy \"" + lanePolicy + "\" (Reject|Replace)");
        ctx.pop();
    }

    public Trigger[] triggers() {
        return triggers;
    }

    /** The move's binding (press-path) trigger — its input binding — or null when it has none. */
    public Trigger.Binding binding()
    {
        for (Trigger t : triggers)
            if (t instanceof Trigger.Binding b) return b;
        return null;
    }

    /** The bound slot NAME, from the binding trigger when present, else the legacy {@code Slot} key. */
    public String effectiveSlot()
    {
        Trigger.Binding binding = binding();
        return binding != null ? binding.slotName() : slot;
    }

    /** The bound variant NAMES, from the binding trigger when present, else the legacy {@code Variants} key. */
    public String[] effectiveVariants()
    {
        Trigger.Binding binding = binding();
        return binding != null ? binding.variantNames() : variants;
    }

    public String slot() {
        return slot;
    }

    /** The gate; after the compiler's normalization this is the authoritative one. */
    public ActionList onStart() {
        return onStart;
    }

    public ActionList onExecute() {
        return onExecute;
    }

    /** The legacy one-list form, or empty once normalized. */
    public ActionList legacyExecute() {
        return legacyExecute;
    }

    /** Compiler: installs the normalized (gate, payload) pair and retires the legacy list. */
    public void setBody(ActionList onStart, ActionList onExecute)
    {
        this.onStart = onStart != null ? onStart : ActionList.EMPTY;
        this.onExecute = onExecute != null ? onExecute : ActionList.EMPTY;
        this.legacyExecute = ActionList.EMPTY;
    }

    public ActionList onFail() {
        return onFail;
    }

    public CooldownDef cooldown() {
        return cooldown;
    }

    public ScaledFloat windupSeconds() {
        return windupSeconds;
    }

    public boolean windupInterruptible() {
        return windupInterruptible;
    }

    public ActionList onWindupStart() {
        return onWindupStart;
    }

    public ScaledFloat recoverySeconds() {
        return recoverySeconds;
    }

    public BufferDef buffer() {
        return buffer;
    }

    public UnlockRequirement[] unlock() {
        return unlock;
    }

    public String lane() {
        return lane;
    }

    public String band() {
        return band;
    }

    public String lanePolicy() {
        return lanePolicy;
    }

    public String[] variants() {
        return variants;
    }

    /**
     * The state names this move declares, with {@code "State"} folded in as one-entry sugar
     * ({@code "States"} wins when both are authored — the same precedence OnMovementStateTrigger
     * uses). Empty means the move declares none, which is SHARED, not "the first state".
     */
    public String[] declaredStates() {
        return states.length > 0 ? states : (state.isEmpty() ? NO_STRINGS : new String[] {state});
    }
}
