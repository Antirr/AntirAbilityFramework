package me.antir.abilityframework.builtin.ability3.combat.clash;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.combat.block.GuardState;

/**
 * A live melee strike: the short window during which this entity's swing can CLASH with an
 * opponent's. Opened by content at strike dispatch (see {@link StrikeWindowOps}), read by
 * {@link MeleeClashSystem} on the damage path, and never persisted — a strike is a moment of
 * combat, exactly like {@link GuardState}.
 *
 * <p>The framework knows nothing about what makes a strike "light", "heavy", armed or unarmed —
 * content encodes that as an opaque {@link #weightTier}/{@link #kindTier} pair (equal pairs are
 * "the same class of strike") and a pre-computed {@link #score}. Two windows meeting resolve by
 * pure number comparison; every threshold and outcome knob rides on the window itself.
 *
 * <p>Cleanup is lazy: a new strike overwrites the old window, {@link MeleeClashSystem} drops an
 * expired one on the next hit, and an untouched one is inert data — no sweep system.
 */
public final class StrikeWindow implements Component<EntityStore>
{
    public static final byte VERDICT_NONE = 0;
    public static final byte VERDICT_WON = 1;
    public static final byte VERDICT_LOST = 2;
    public static final byte VERDICT_CANCELLED = 3;

    /** World tick the strike was dispatched — the window's origin. */
    public long openTick;
    /** Last world tick this strike can enter a clash. */
    public long expireTick;

    /** Content-computed contest score (attribute × weight × class × speed, or anything else). */
    public double score;
    /** Content-defined weight class (e.g. 0 = light, 1 = heavy). Compared for equality only. */
    public int weightTier;
    /** Content-defined strike kind (e.g. 0 = unarmed, 1 = tool). Compared for equality only. */
    public int kindTier;

    /**
     * Cross-class cancel band: when the two windows differ in weight or kind, a score ratio
     * below this cancels both strikes instead of handing the stronger side the win.
     */
    public float cancelBand = 1.15f;
    /**
     * Same-class dominate threshold: when the classes match, the ratio must clear this (higher)
     * bar for the stronger side to power through — otherwise equal strikes cancel.
     */
    public float sameClassDominateRatio = 1.75f;

    /**
     * How much of this strike's clash score is lost when it meets the opponent OFF-AXIS rather than
     * square-on (0 = direction does not affect the contest at all; 1 = a dead-side meeting scores
     * nothing). Applied per side at resolve time — each fighter is judged on how squarely THEY were
     * facing — so catching someone side-on beats them even off a weaker swing, and two fighters who
     * charge each other head-on get the full, even contest.
     */
    public float offAxisPenalty;
    /** Floor on the off-axis factor — see {@link #offAxisPenalty}. */
    public float offAxisFloor;

    /** Half-angle of the mutual-facing test, in degrees (both sides must face each other). */
    public float coneHalfAngleDeg = 75f;
    /** Max separation for a clash — a sanity bound on top of the strikes' own hit detection. */
    public float maxClashRange = 4.5f;

    /** Loser lockout, in seconds (move cooldowns on the dispatching ability). */
    public float staggerSeconds = 0.8f;
    /** Knockback magnitude applied to the loser, away from the winner. */
    public float loserKnockback = 3.5f;
    /** Mutual nudge applied to both sides on a cancel. */
    public float cancelKnockback = 1.2f;
    /** Vertical component of clash knockback. */
    public float knockUp = 0.15f;

    /** Feedback ids for the midpoint burst; the stronger side's window supplies them. */
    public String clashParticle = "";
    public String clashSound = "";
    /** Signal ids fired at each participant (opponent seeded as target). Empty = default ids. */
    public String winSignal = "";
    public String loseSignal = "";
    public String cancelSignal = "";

    /** Dispatching ability's book slot — the stagger cools its moves down. -1 = none. */
    public int abilitySlot = -1;
    /** Move count of the dispatching ability's program (all moves are cooled on a stagger). */
    public int moveCount;
    /**
     * Live CAST-entry id of the dispatching cast, for the visual swing interrupt. -1 = none.
     *
     * <p>Cast-side only, and it names its container: a swing that can be interrupted by losing a
     * clash IS a cast timeline, and the two containers keep independent id spaces, so an int with
     * no container would be ambiguous the moment anything else recorded one here.
     */
    public int castEntryId = -1;

    /** Set at first contact: the opponent this window resolved against (null = unresolved). */
    public Ref<EntityStore> resolvedOpponent;
    public byte verdict = VERDICT_NONE;
    public long resolvedTick;
    public double opponentScore;
    public double resolvedRatio;

    /**
     * True once a removal has been queued on a command buffer for this window. Removals are
     * deferred to the buffer's consume, so a second remove queued the same tick (two damage
     * events, or a close on top of an expiry drop) would hit an archetype that no longer has
     * the type and throw — this flag is the guard. Not cloned: a copy is a live component.
     */
    public transient boolean removalQueued;

    public StrikeWindow() {}

    public static ComponentType<EntityStore, StrikeWindow> getComponentType() {
        return AbilitiesModule.strikeWindowType();
    }

    /** True while this window can still enter a NEW clash at {@code tick}. */
    public boolean isOpen(long tick) {
        return !removalQueued && tick <= expireTick && resolvedOpponent == null;
    }

    /** True when this window already resolved against {@code other} (the reciprocal hit). */
    public boolean isResolvedAgainst(Ref<EntityStore> other) {
        return resolvedOpponent != null && AbilityContext.sameEntity(resolvedOpponent, other);
    }

    /** True when the pair record itself has gone stale and should stop gating new clashes. */
    public boolean resolutionExpired(long tick) {
        return resolvedOpponent != null && tick > expireTick;
    }

    @Override
    public Component<EntityStore> clone()
    {
        StrikeWindow c = new StrikeWindow();
        c.openTick = this.openTick;
        c.expireTick = this.expireTick;
        c.score = this.score;
        c.weightTier = this.weightTier;
        c.kindTier = this.kindTier;
        c.cancelBand = this.cancelBand;
        c.sameClassDominateRatio = this.sameClassDominateRatio;
        c.coneHalfAngleDeg = this.coneHalfAngleDeg;
        c.maxClashRange = this.maxClashRange;
        c.staggerSeconds = this.staggerSeconds;
        c.loserKnockback = this.loserKnockback;
        c.cancelKnockback = this.cancelKnockback;
        c.knockUp = this.knockUp;
        c.clashParticle = this.clashParticle;
        c.clashSound = this.clashSound;
        c.winSignal = this.winSignal;
        c.loseSignal = this.loseSignal;
        c.cancelSignal = this.cancelSignal;
        c.abilitySlot = this.abilitySlot;
        c.moveCount = this.moveCount;
        c.castEntryId = this.castEntryId;
        c.resolvedOpponent = this.resolvedOpponent;
        c.verdict = this.verdict;
        c.resolvedTick = this.resolvedTick;
        c.opponentScore = this.opponentScore;
        c.resolvedRatio = this.resolvedRatio;
        return c;
    }
}
