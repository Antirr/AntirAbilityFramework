package me.antir.abilityframework.builtin.ability7.compile;

import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.InteractionCameraSettings;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;

import javax.annotation.Nullable;

/**
 * One move of a compiled ability: its input, charge stages, costs, phases and hooks. Immutable and
 * shared; every number that can change per entity is an {@link Expr} over the instance's baked
 * params, or a param slot read directly.
 */
public final class CompiledMove
{
    public enum Undercharged { FIZZLE, CANCEL, FIRE }

    public enum PayAt { GATE, ACTIVATE }

    /** What ends the Active phase: its Duration, letting go of the key, or pressing it again. */
    public enum Until { TIME, RELEASE, PRESS }

    /** {@link #everyPhases} bits. */
    public static final int PHASE_CHARGE = 1;
    public static final int PHASE_ACTIVE = 2;

    public final int index;
    public final String name;
    /** The key this move is pressed with, or null for a move only NPCs, commands and triggers start. */
    @Nullable
    public final InteractionType input;
    /** Whole condition, or null for the plain move on its key. */
    @Nullable
    public final Expr when;
    /** {@link #when} split on top-level {@code &&}, normalised source text per atom; specificity compares these. */
    public final String[] whenAtoms;
    /** Per atom: 0 predicted (native condition), 1 synced (binder), 2 server (round trip). */
    public final int[] whenTiers;
    /** Per atom: the compiled atom itself. */
    public final Expr[] whenExprs;
    /** Per predicted atom: the movement flag ({@code Symbol.M_*}) and the value it must have; -1 elsewhere. */
    public final int[] whenMovement;
    public final boolean[] whenMovementValue;
    /** Combo: the move (index) this one follows, or -1; it is only offered within {@link #comboWithin} seconds of that move activating. */
    public final int comboAfter;
    public final Expr comboWithin;
    public final int lane;
    public final boolean enabledByDefault;
    /** {@code SteerOnRelease}: the client reports its keys' steer as the move goes off, so {@code Dir.*} and a steered Spawn follow the keys held then. */
    public final boolean steerOnRelease;
    /**
     * {@code SlotHold}: whether a charge pressed from its slot key waits out {@code SlotHoldSeconds} first, so a tap only focuses
     * (true by default). Read by the binder, so it may read synced terms: Pull Orb's chant is pressed at once while an orb is held.
     */
    public final Expr slotHold;

    // ---- charge ----
    public final Stage[] stages;
    public final boolean hang;
    public final Expr minStages;
    /** Stages already reached at the press (banked charge); evaluated in the cast frame. */
    public final Expr startStage;
    public final Undercharged undercharged;

    // ---- costs and cooldown ----
    public final int[] costStats;
    public final Expr[] costAmounts;
    /** A cost entry naming a host resource rather than a stat: {@code costStats[i] <= RESOURCE}. */
    public static final int RESOURCE = -2;

    public static int resourceCost(int resourceIndex) {
        return RESOURCE - resourceIndex;
    }

    /** The resource index a cost entry names, or -1 for a stat. */
    public static int costResource(int costStat) {
        return costStat <= RESOURCE ? RESOURCE - costStat : -1;
    }

    /** Per cost entry: paid at the press (the gate), else at activation. */
    public final boolean[] costGate;
    public final PayAt payAt;
    public final Expr cooldown;
    /** 1 when the move has a charge pool (its size is {@link #chargesExpr}, baked per instance), 0 = plain cooldown. */
    public final int charges;
    /** Pool size per level ({@code Charges}); null without a pool. */
    @Nullable
    public final Expr chargesExpr;
    /** Seconds a pool is locked once its last charge is spent, then it refills whole; null = it only trickles. */
    @Nullable
    public final Expr lockout;
    /** Least seconds between two spends of a pool (or two casts of a plain cooldown); null = none. */
    @Nullable
    public final Expr between;
    /** Move whose cooldown row this one shares ({@code CooldownGroup}); its own index when it shares none. */
    public final int cooldownRow;
    /** {@code CooldownAt: Manual}: activation spends nothing; a {@code Cooldown { Consume }} op does. */
    public final boolean cooldownManual;

    // ---- active / recover ----
    public final Expr duration;
    public final Until until;
    /** Move speed while Active (a held or toggled move); 1 = unchanged. */
    public final Expr activeMoveSpeed;
    /** Timers: interval, hook, and the phases ({@code PHASE_*} bits) they run in. */
    public final Expr[] everyIntervals;
    public final Hook[] everyHooks;
    public final int[] everyPhases;
    /** Marks: seconds into the Active phase, and the hook run then. */
    public final Expr[] atTimes;
    public final Hook[] atHooks;
    public final Expr recover;

    // ---- interruption ----
    public final boolean failOnDamage;
    public final boolean cancelOnOtherClick;
    /** Damage pushes the clock back; null for none. */
    @Nullable
    public final Pushback pushback;

    // ---- hooks ----
    public final Hook onStart;
    public final Hook onActivate;
    /** When the cast and everything it spawned have all ended (see {@code runtime.CastToken}); on the caster. */
    public final Hook onSettled;
    /** Indexed by {@link EndReason#ordinal()}; null where nothing specific is authored. */
    public final Hook[] onEnd;
    public final Hook onEndSuccess;
    public final Hook onEndCancel;
    public final Hook onEndAny;

    // ---- end policy ----
    /** Indexed by end reason: fraction of gate costs refunded. */
    public final float[] refund;
    /** Indexed by end reason: fraction of the cooldown applied; NaN where the default applies. */
    public final float[] cooldownOn;
    /** Roster groups whose entities end with the cast. */
    public final int[] endOwned;

    // ---- presentation / trust ----
    /** What a HUD or wheel shows for this move; every field may be null (the host falls back to the ability's). */
    public final Display display;
    public final boolean confirm;
    @Nullable
    public final Anim activateAnimation;
    @Nullable
    public final Anim fizzleAnimation;
    /** While charging (from the press), and once the last stage is reached and held. */
    @Nullable
    public final Anim chargeAnimation;
    @Nullable
    public final Anim holdAnimation;
    /** Send a notification naming each stage as it is reached. */
    public final boolean announce;
    /** Its Active phase runs the ability's Modes (shows their effects, tells when the mode in force changes). */
    public final boolean runsModes;
    /** Presses of {@link #input} in quick succession this move answers (2 = a double tap); 1 = a plain press. */
    public final int taps;
    /** A movement gesture that presses the move instead of a key ({@code Input: "Crouch"}: crouching, or a double crouch with {@code Taps: 2}); 0 = none. */
    public final int gesture;
    public static final int GESTURE_CROUCH = 1;
    @Nullable
    public final String activateSound;
    public final float activateRunTime;
    /** Camera effect and walk speed while the activation's chain runs ({@code RunTime}): a swing's shake and plant. */
    @Nullable
    public final String activateCamera;
    public final float activateMoveSpeed;
    /**
     * What a release before the first stage plays (or an instant move's press): a native weapon string, the
     * client picking each swing. Null = none. A stage's own {@link Stage#chain} covers releases from it on.
     */
    @Nullable
    public final Chain chain;
    /** {@code Charge.Optional}: the charge exists for a player only while one of its stages' decks has a playable card. */
    public final boolean chargeOptional;
    /** {@code Charge.Hud}: show ability7's charge bar while it charges (default true; a weapon-like hold wants none). */
    public final boolean chargeHud;
    /** The token a press of this move leaves for the ability's Specials (Token), and a held release's (Charge.Token); NONE = none. */
    public final byte token;
    public final byte holdToken;
    /** Hash of everything presentational the generated chain carries (camera, mouse, flags). */
    public final int shellStyle;

    // ---- interrupt rules (tag masks) ----
    public final long tags;
    public final long interrupting;
    public final long interruptedBy;
    public final long blocking;
    public final long blockedBy;

    CompiledMove(Builder b)
    {
        this.index = b.index;
        this.name = b.name;
        this.input = b.input;
        this.when = b.when;
        this.whenAtoms = b.whenAtoms;
        this.whenTiers = b.whenTiers;
        this.whenExprs = b.whenExprs;
        this.whenMovement = b.whenMovement;
        this.whenMovementValue = b.whenMovementValue;
        this.comboAfter = b.comboAfter;
        this.comboWithin = b.comboWithin;
        this.lane = b.lane;
        this.enabledByDefault = b.enabledByDefault;
        this.steerOnRelease = b.steerOnRelease;
        this.slotHold = b.slotHold;
        this.stages = b.stages;
        this.hang = b.hang;
        this.minStages = b.minStages;
        this.startStage = b.startStage;
        this.undercharged = b.undercharged;
        this.costStats = b.costStats;
        this.costAmounts = b.costAmounts;
        this.costGate = b.costGate;
        this.payAt = b.payAt;
        this.cooldown = b.cooldown;
        this.charges = b.charges;
        this.chargesExpr = b.chargesExpr;
        this.lockout = b.lockout;
        this.between = b.between;
        this.cooldownRow = b.cooldownRow < 0 ? b.index : b.cooldownRow;
        this.cooldownManual = b.cooldownManual;
        this.duration = b.duration;
        this.until = b.until;
        this.activeMoveSpeed = b.activeMoveSpeed;
        this.everyIntervals = b.everyIntervals;
        this.everyHooks = b.everyHooks;
        this.everyPhases = b.everyPhases;
        this.atTimes = b.atTimes;
        this.atHooks = b.atHooks;
        this.recover = b.recover;
        this.failOnDamage = b.failOnDamage;
        this.cancelOnOtherClick = b.cancelOnOtherClick;
        this.pushback = b.pushback;
        this.onStart = b.onStart;
        this.onActivate = b.onActivate;
        this.onSettled = b.onSettled;
        this.onEnd = b.onEnd;
        this.onEndSuccess = b.onEndSuccess;
        this.onEndCancel = b.onEndCancel;
        this.onEndAny = b.onEndAny;
        this.refund = b.refund;
        this.cooldownOn = b.cooldownOn;
        this.endOwned = b.endOwned;
        this.display = b.display;
        this.confirm = b.confirm;
        this.activateAnimation = b.activateAnimation;
        this.fizzleAnimation = b.fizzleAnimation;
        this.chargeAnimation = b.chargeAnimation;
        this.holdAnimation = b.holdAnimation;
        this.announce = b.announce;
        this.runsModes = b.runsModes;
        this.taps = b.taps;
        this.gesture = b.gesture;
        this.activateSound = b.activateSound;
        this.activateRunTime = b.activateRunTime;
        this.activateCamera = b.activateCamera;
        this.activateMoveSpeed = b.activateMoveSpeed;
        this.chain = b.chain;
        this.chargeOptional = b.chargeOptional;
        this.chargeHud = b.chargeHud;
        this.token = b.token;
        this.holdToken = b.holdToken;
        this.shellStyle = b.shellStyle;
        this.tags = b.tags;
        this.interrupting = b.interrupting;
        this.interruptedBy = b.interruptedBy;
        this.blocking = b.blocking;
        this.blockedBy = b.blockedBy;
    }

    public boolean hasCharge() {
        return stages.length > 0;
    }

    /**
     * The chain a release after {@code reached} stages plays: the move's own before the first stage, else
     * the last reached stage's. Null = the release plays the move's {@code Animation}.
     */
    @Nullable
    public Chain chainFor(int reached)
    {
        if (reached <= 0 || stages.length == 0) return chain;
        return stages[Math.min(reached, stages.length) - 1].chain();
    }

    /** The token a release with {@code reached} stages leaves: the move's Token for a tap, its Charge.Token (default the held form) for a hold. */
    public byte tokenFor(int reached)
    {
        if (reached <= 0) return token;
        return holdToken != Tokens.NONE ? holdToken : Tokens.held(token);
    }

    /** A held or toggled move: Active lasts until the key says so, not just a Duration. */
    public boolean isSustained() {
        return until != Until.TIME;
    }

    /** Specificity for ordering moves on one key: more conditions first. */
    public int specificity() {
        return whenAtoms.length + (comboAfter >= 0 ? 1 : 0);
    }

    /**
     * One charge stage. {@code time} is the stage's own duration in seconds (not cumulative).
     * {@code moveSpeed}, the mouse sensitivity and the camera are already resolved to "keep the
     * previous stage's" where the author left them out.
     */
    public record Stage(String key, String name, Expr time, Expr moveSpeed, @Nullable Anim animation, Hook onReach,
                        float mouseSensitivity, float mouseSensitivityDuration, @Nullable InteractionCameraSettings camera, @Nullable Chain chain) {}

    /**
     * A string of swings on one release bracket, played like a native weapon: the client picks the step (the
     * one after the last within {@code within} seconds, else the first) and plays it at once. Either literal
     * {@code steps}, or a DECK: the player's own cards in the slots of deck {@code deck} ({@code size} of
     * them, {@code defaults} until the player sets one), each card an ability whose move {@code cardMove}
     * (else its first) is both the swing the client plays and the cast the server runs. {@code open} names
     * the owning ability's var holding how many slots are usable (null = all); with {@code required} the
     * move is only offered while the deck has a playable card (a trigger row: empty means the key does
     * whatever the next move on it does, or nothing).
     */
    public record Chain(ChainStep[] steps, @Nullable String deck, int size, String[] defaults, String cardMove, float within,
                        @Nullable String open, boolean required)
    {
        public boolean isDeck() {
            return deck != null;
        }
    }

    /**
     * Press patterns ({@code Specials}, ability level): {@code size} slots the player fills with (keys, card),
     * {@code defaults} until they do, {@code open} (a var) of them usable. When the presses within {@code within}
     * seconds of each other, ending with this one, spell a slot's keys, that slot's card plays instead of what
     * the press would have played (the longest match wins) and leaves its {@code C<slot>} token.
     */
    public record Specials(int size, @Nullable String open, float within, int minKeys, String cardMove, Special[] defaults) {}

    /**
     * One pattern slot: its keys (oldest first, {@link Tokens}) and the card it plays. A page edits the two
     * apart, so either may be missing for a while (no keys yet, or a key waiting for a card); only a slot with
     * both, and legal keys, plays.
     */
    public record Special(byte[] keys, String card)
    {
        public boolean isEmpty() {
            return keys.length == 0 && card.isEmpty();
        }

        /** Saved form: {@code "L L H=Rising_Dragon"}, {@code "=Rising_Dragon"} (no keys) or {@code "L L H="} (no card). */
        public String save() {
            return Tokens.format(keys) + "=" + card;
        }

        /** The saved form back; null for an empty or broken slot. */
        @Nullable
        public static Special load(@Nullable String saved)
        {
            if (saved == null) return null;
            int eq = saved.indexOf('=');
            if (eq < 0) return null;
            byte[] keys = Tokens.parse(saved.substring(0, eq));
            Special s = keys == null ? null : new Special(keys, saved.substring(eq + 1));
            return s == null || s.isEmpty() ? null : s;
        }
    }

    /**
     * One swing: what the client plays at the release and how long its chain runs after it ({@code runTime},
     * the window in which a click is queued), slowed to {@code moveSpeed}.
     */
    public record ChainStep(@Nullable Anim animation, @Nullable String sound, @Nullable String cameraEffect, float runTime, float moveSpeed) {}

    /** An animation clip, from an item animation set ({@code Set}) or the entity's own model when null. */
    public record Anim(String id, @Nullable String set) {}

    /**
     * Damage pushes the clock back by {@code minDelay..maxDelay} seconds, scaled by the hit between
     * {@code minDamage} and {@code maxDamage}, at most {@code maxTotal} per cast (the native
     * {@code ChargingDelay}).
     */
    public record Pushback(float minDelay, float maxDelay, float maxTotal, float minDamage, float maxDamage)
    {
        public float delayFor(float damage)
        {
            float span = maxDamage - minDamage;
            float t = span <= 0f ? 1f : Math.max(0f, Math.min(1f, (damage - minDamage) / span));
            return minDelay + (maxDelay - minDelay) * t;
        }
    }

    static final class Builder
    {
        int index;
        String name;
        InteractionType input;
        Expr when;
        String[] whenAtoms = new String[0];
        int[] whenTiers = new int[0];
        Expr[] whenExprs = new Expr[0];
        int[] whenMovement = new int[0];
        boolean[] whenMovementValue = new boolean[0];
        int comboAfter = -1;
        Expr comboWithin = Expr.ZERO;
        int lane;
        boolean enabledByDefault = true;
        boolean steerOnRelease;
        Expr slotHold = Expr.of(1f);
        Stage[] stages = new Stage[0];
        boolean hang = true;
        Expr minStages = Expr.ZERO;
        Expr startStage = Expr.ZERO;
        Undercharged undercharged = Undercharged.FIZZLE;
        int[] costStats = new int[0];
        Expr[] costAmounts = new Expr[0];
        boolean[] costGate = new boolean[0];
        PayAt payAt = PayAt.GATE;
        Expr cooldown = Expr.ZERO;
        int charges;
        int gesture;
        Expr chargesExpr, lockout, between;
        int cooldownRow = -1;
        boolean cooldownManual;
        String cooldownGroup;
        Expr duration = Expr.ZERO;
        Until until = Until.TIME;
        Expr activeMoveSpeed = Expr.ONE;
        Expr[] everyIntervals = new Expr[0];
        Hook[] everyHooks = new Hook[0];
        int[] everyPhases = new int[0];
        Expr[] atTimes = new Expr[0];
        Hook[] atHooks = new Hook[0];
        Expr recover = Expr.ZERO;
        boolean failOnDamage;
        boolean cancelOnOtherClick;
        Pushback pushback;
        Hook onStart = Hook.EMPTY, onActivate = Hook.EMPTY, onSettled = Hook.EMPTY;
        Hook[] onEnd = new Hook[EndReason.COUNT];
        Hook onEndSuccess = Hook.EMPTY, onEndCancel = Hook.EMPTY, onEndAny = Hook.EMPTY;
        float[] refund = new float[EndReason.COUNT];
        float[] cooldownOn = new float[EndReason.COUNT];
        int[] endOwned = new int[0];
        Display display = Display.NONE;
        boolean confirm;
        Anim activateAnimation, fizzleAnimation, chargeAnimation, holdAnimation;
        boolean announce;
        boolean runsModes;
        int taps = 1;
        String activateSound;
        float activateRunTime;
        String activateCamera;
        float activateMoveSpeed = 1f;
        Chain chain;
        boolean chargeOptional;
        boolean chargeHud = true;
        byte token;
        byte holdToken;
        int shellStyle;
        long tags, interrupting, interruptedBy, blocking, blockedBy;

        CompiledMove build() {
            return new CompiledMove(this);
        }
    }
}
