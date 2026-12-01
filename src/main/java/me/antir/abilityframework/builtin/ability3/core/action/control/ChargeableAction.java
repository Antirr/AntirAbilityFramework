package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.charge.ChargeReadout;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloatArray;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Input-held charging as an action (moves-runners-dispatch design 4.2/4.4): MUST sit at
 * the ROOT of a move's program — input charge is a client protocol concern (the client
 * only holds when it received {@code chargedNext} thresholds, R11), so the compiler
 * HOISTS MinSeconds/MaxSeconds/Thresholds into the move's charge metadata where the
 * activation gate and the per-slot sync seam read them. A non-root input charge is a
 * compile error; nested time-based charging is {@code Windup}.
 *
 * <p>At runtime this action is transparent: the held seconds were gated and converted to
 * {@code chargeFraction} at activation, and the charged payload is the move's
 * {@code OnExecute}. It closes the gate rather than opening the payload, so it is the LAST
 * thing in {@code OnStart}:
 *
 * <pre>"OnStart":   [ { "Type": "Chargeable", "MinSeconds": 0.3, "MaxSeconds": 2.0 } ],
 * "OnExecute": [ { "Type": "DealDamage", ... } ]</pre>
 *
 * <p>{@code Actions} and the bare-Chargeable-absorbs-the-remainder transform belong to the
 * legacy one-list {@code Execute} spelling, which the compiler normalizes by lifting that
 * payload back out into {@code OnExecute}; both go when the key does.
 */
public class ChargeableAction implements Action
{
    /**
     * Declared ABOVE the codec, not beside the fields it defaults: the codec's setter lambda names it,
     * and a static initialiser may not read a static field declared later in the file (javac rejects
     * it as an illegal forward reference). Moving it down groups it with {@link #stepNames} and stops
     * the class compiling.
     */
    private static final String[] NO_NAMES = new String[0];

    public static final BuilderCodec<ChargeableAction> CODEC = BuilderCodec.builder(ChargeableAction.class, ChargeableAction::new)
        .append(new KeyedCodec<>("MinSeconds", ScaledFloat.CODEC), (a, v) -> a.minSeconds = v, a -> a.minSeconds)
        .documentation("Releases held shorter than this are denied (NOT_CHARGED).").add()
        .append(new KeyedCodec<>("MaxSeconds", ScaledFloat.CODEC, true), (a, v) -> a.maxSeconds = v, a -> a.maxSeconds)
        .documentation("Held seconds at which chargeFraction reaches 1.0.").add()
        .append(new KeyedCodec<>("Thresholds", ScaledFloatArray.CODEC), (a, v) -> a.thresholds = v, a -> a.thresholds)
        .documentation("Client charge-tier thresholds in seconds (hoisted to slot metadata for the sync seam; "
                + "defaults to [MaxSeconds]). Each element may be a literal, an \"@Param\" reference, or a formula.").add()
        .append(new KeyedCodec<>("StepNames", Codec.STRING_ARRAY, true), (a, v) -> a.stepNames = v != null ? v : NO_NAMES, a -> a.stepNames)
        .documentation("Display name for each Thresholds step, in order (\"Phase\", \"Twilight\", ...). Purely "
                + "descriptive: hoisted to the move's charge metadata so a charge HUD can name the steps of a hold "
                + "BEFORE they are crossed, which the OnTier list cannot tell it (those names live inside action "
                + "params that have not run yet). Omit for an unnamed charge; a short list just leaves later steps "
                + "unnamed.").add()
        .append(new KeyedCodec<>("Readout", ChargeReadout.CODEC), (a, v) -> a.readout = v, a -> a.readout)
        .documentation("What a charge readout should show for this hold — { Steps, Output, Progress }, each "
                + "independent. Omit to infer: Steps+Output when StepNames are authored, nothing when they are "
                + "not. Author an empty {} on a charge used only as a HOLD DETECTOR (a short Threshold telling a "
                + "tap from a hold), where a readout would be noise.").add()
        .append(new KeyedCodec<>("BoostVar", Codec.STRING), (a, v) -> a.boostVar = v, a -> a.boostVar)
        .documentation("AbilityData number key whose banked units add to the charge fraction at activation "
                + "(pre-charged stacks let a tap fire fully charged); the value is NOT consumed — clear it after "
                + "a successful cast with ModifyData Set 0.").add()
        .append(new KeyedCodec<>("BoostPerUnit", ScaledFloat.CODEC), (a, v) -> a.boostPerUnit = v, a -> a.boostPerUnit)
        .documentation("Charge fraction each BoostVar unit is worth (default 0.25 = four units for full charge).").add()
        .append(new KeyedCodec<>("OnTier", ActionList.CODEC), (a, v) -> a.onTier = v, a -> a.onTier)
        .documentation("Runs LIVE each time a Thresholds entry is crossed while the input is held (one hold walks "
                + "every tier in sequence, old ChargeAbilityInteraction semantics) — charge fraction = the crossed "
                + "threshold. Release still runs the payload as usual.").add()
        .append(new KeyedCodec<>("CastAtFull", Codec.BOOLEAN), (a, v) -> a.castAtFull = v, a -> a.castAtFull)
        .documentation("True = the move casts ITSELF the moment the held charge reaches MaxSeconds (the native "
                + "engine's AllowIndefiniteHold:false auto-fire, per-move and data-driven); the eventual release "
                + "does nothing. Default false = the cast fires on release, however long the hold.").add()
        .append(new KeyedCodec<>("Consume", Codec.BOOLEAN), (a, v) -> a.consume = v, a -> a.consume)
        .documentation("Charge-bank mode for this move (only meaningful when the ability declares a ChargeBank). "
                + "true (default) = USE: the banked \"combo\" charge is added to this cast's charge (surfacing as "
                + "chargeFraction / chargeLevel) and SPENT on success. false = BUILD: this move's charge is added to the "
                + "bank and KEPT (a focus move). Abilities with no ChargeBank ignore the bank regardless.").add()
        .append(new KeyedCodec<>("Actions", ActionList.CODEC), (a, v) -> a.actions = v, a -> a.actions)
        .documentation("The charged payload; omit to absorb the remainder of the enclosing list.").add()
        .build();

    private ScaledFloat minSeconds = ScaledFloat.of(0.0f);
    private ScaledFloat maxSeconds = ScaledFloat.of(1.0f);
    private ScaledFloatArray thresholds = ScaledFloatArray.EMPTY;
    private String[] stepNames = NO_NAMES;
    /** Null until link() infers it from whether StepNames were authored. */
    private ChargeReadout readout;
    private String boostVar;
    private ScaledFloat boostPerUnit = ScaledFloat.of(0.25f);
    private boolean consume = true;
    private boolean castAtFull;
    private transient int boostVarKey = -1;
    private ActionList onTier = ActionList.EMPTY;
    private ActionList actions = ActionList.EMPTY;

    /** Set by the compiler's root scan; a Chargeable that was never hoisted is mis-nested. */
    private boolean hoisted;

    /**
     * Transparent marker: it declares the shape of the cast and does no work, so it is legal in
     * the pure gate that is {@code OnStart} — the same standing {@code Channeled} has.
     */
    @Override
    public boolean sideEffectFree() {
        return true;
    }

    /** Whether this Chargeable has no explicit Actions — the flat transform's target. */
    public boolean isBare() {
        return actions.isEmpty();
    }

    /** The flat transform (ActionList): the list remainder becomes the charged payload. */
    public void absorbContinuation(ActionList continuation)
    {
        this.actions = continuation;
    }

    /** Compiler root scan: this Chargeable's window is hoisted into the move metadata. */
    public void markHoisted()
    {
        hoisted = true;
    }

    public ScaledFloat minSeconds() {
        return minSeconds;
    }

    public ScaledFloat maxSeconds() {
        return maxSeconds;
    }

    /** Authored tiers baked to plain seconds, or empty (callers default to [MaxSeconds]). */
    public float[] thresholds() {
        return thresholds.values();
    }

    /** Authored per-step display names, or empty. May be SHORTER than the thresholds. */
    public String[] stepNames() {
        return stepNames;
    }

    /** What a readout should show for this hold; resolved (never null) after {@link #link}. */
    public ChargeReadout readout() {
        return readout != null ? readout : ChargeReadout.NONE;
    }

    /** Interned BoostVar data key, or -1 when the move has no banked-charge boost. */
    public int boostVarKey() {
        return boostVarKey;
    }

    public ScaledFloat boostPerUnit() {
        return boostPerUnit;
    }

    /** Charge-bank mode (gated by the ability declaring a ChargeBank): true = USE (spend), false = BUILD (bank + keep). */
    public boolean consume() {
        return consume;
    }

    /** True = auto-cast the move when the hold reaches MaxSeconds (fire-at-full instead of fire-on-release). */
    public boolean castAtFull() {
        return castAtFull;
    }

    /** The live per-threshold list (empty = nothing runs during the hold). */
    public ActionList onTier() {
        return onTier;
    }

    /** The charged payload (explicit Actions, or the absorbed list remainder). */
    public ActionList payload() {
        return actions;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (!hoisted)
            ctx.error("Chargeable must sit at the ROOT of a move's program — input charge is client-protocol "
                + "bound (design 4.4); use Windup for nested time-based charging");
        minSeconds.resolve(ctx, "MinSeconds");
        minSeconds.validateRange(ctx, "MinSeconds", 0.0f, 3600.0f);
        maxSeconds.resolve(ctx, "MaxSeconds");
        maxSeconds.validateRange(ctx, "MaxSeconds", 0.0f, 3600.0f);
        if (boostVar != null && !boostVar.isEmpty()) boostVarKey = DataKeys.intern(boostVar);
        boostPerUnit.resolve(ctx, "BoostPerUnit");
        boostPerUnit.validateRange(ctx, "BoostPerUnit", 0.0f, 1.0f);
        thresholds.resolve(ctx, "Thresholds");
        if (!onTier.isEmpty() && thresholds.isEmpty())
            ctx.error("OnTier needs authored Thresholds (the crossings that fire it)");
        // More names than steps is always an authoring slip — the surplus could never be reached, and
        // silently dropping them would leave a HUD naming a chant one step shorter than it reads.
        int steps = thresholds.isEmpty() ? 1 : thresholds.values().length;
        if (stepNames.length > steps)
            ctx.error("StepNames has " + stepNames.length + " entries but the charge only has " + steps
                + " step(s) — a name past the last threshold can never be shown");
        // Inferred here rather than at the field default, because it depends on another field: naming
        // your steps IS the request for a readout, and a bare hold detector asks for nothing.
        if (readout == null)
            readout = stepNames.length > 0 ? ChargeReadout.NAMED : ChargeReadout.NONE;
        onTier.link(ctx, "OnTier");
        actions.link(ctx, "Actions");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        onTier.compile(builder);
        actions.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // The held-time gate and chargeFraction happened at activation off the hoisted
        // metadata — by here charging is already resolved; just run the payload.
        actions.run(ctx);
    }
}
