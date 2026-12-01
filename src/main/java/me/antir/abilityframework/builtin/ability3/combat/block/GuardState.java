package me.antir.abilityframework.builtin.ability3.combat.block;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.util.Facing;

/**
 * A live guard: the runtime half of the {@code Guard} action, read by {@link GuardSystem} on the
 * damage path and by {@link GuardStateBlockingProvider} on the blocking seam. Raised in a guard
 * channel's {@code OnStart} and dropped in its {@code OnEnd}, so it exists exactly as long as the
 * pose is held.
 *
 * <p>The parry window needs no bookkeeping of its own — the channel already knows when it started,
 * so the window is simply "the world tick has not passed {@link #parryEndTick}". It is consumed by
 * the first hit it answers ({@link #parryUsed}), so one raise buys one parry: spamming the guard
 * key cannot chain perfect parries, which is what the block-spam cooldown exists to prevent in
 * mods that instead poll for the block's rising edge.
 *
 * <p>Transient by design (registered factory-only, never named): a guard is a moment of combat,
 * and a saved one would restore a defender permanently blocking with no channel to drop it.
 */
public final class GuardState implements Component<EntityStore>
{
    /** World tick the guard was raised — the parry window's origin. */
    public long startTick;
    /** Last world tick the parry window answers a hit; {@code < startTick} disables parrying. */
    public long parryEndTick;
    /**
     * Safety expiry. {@code OnEnd} normally drops the guard, but a channel torn down along an
     * unexpected path (entity removal mid-cast) would otherwise strand it — after this tick the
     * guard stops applying and clears itself on the next hit.
     */
    public long expireTick;

    /** Half-angle of the frontal arc, in degrees. 90 = front hemisphere, 180 = omnidirectional. */
    public float coneHalfAngleDeg = 90f;

    /**
     * How much of the parry window is lost to a strike arriving from the defender's SIDE rather than
     * head-on (0 = direction does not matter, the window is the same everywhere in the arc; 1 = a
     * dead-side strike is unparryable). Applied at hit time, not at raise time — where the attack
     * comes from is not knowable when the arms go up.
     *
     * <p>The block is untouched by this: a guard held sideways still absorbs, it just cannot READ.
     * That difference is the whole point — it makes turning to face the attack the skill, and leaves
     * blocking as the thing you fall back on when you did not.
     */
    public float parryOffAxisPenalty;
    /** Floor on the off-axis factor, so a steep angle is very hard rather than exactly impossible. */
    public float parryOffAxisFloor;

    /** Incoming-damage multiplier for a sustained block. 0 negates, 1 does nothing. */
    public float damageMultiplier = 0.5f;
    /** Incoming-damage multiplier for a hit caught inside the parry window. */
    public float parryDamageMultiplier;
    /** Fraction of the ORIGINAL hit returned to the attacker on a parry; 0 disables the reflect. */
    public float reflectPercent;

    /** Stamina drained per blocked hit. Failing to pay is the guard break. */
    public float staminaPerHit;

    /** True once the parry window has answered a hit; the guard falls back to plain blocking. */
    public boolean parryUsed;

    /**
     * The spam step this raise was shortened by — display and debug only. The AUTHORITATIVE counter
     * lives in {@link GuardRhythm}'s {@code AbilityData} keys, because it has to survive the guard
     * being dropped: the whole mechanic is about consecutive RAISES, and this component ceases to
     * exist between them.
     */
    public int spamStep;

    /** Feedback ids applied inline by {@link GuardSystem} (the native {@code BlockedEffects}). */
    public String blockSound = "";
    public String blockParticle = "";
    public String parrySound = "";
    public String parryParticle = "";
    public String breakSound = "";

    /**
     * Signal ids fired at the defender on each outcome, seeded with the ATTACKER as the target —
     * so an {@code OnSignal} move can counter, stagger, or buff with the full action vocabulary
     * without any of it being hardcoded here. Empty = fire nothing.
     */
    public String blockSignal = "";
    public String parrySignal = "";
    public String breakSignal = "";

    public GuardState() {}

    public static ComponentType<EntityStore, GuardState> getComponentType() {
        return AbilitiesModule.guardStateType();
    }

    /** True while the guard still applies at {@code tick}. */
    public boolean isActive(long tick) {
        return expireTick <= 0L || tick <= expireTick;
    }

    /** True when a hit arriving at {@code tick} lands inside the unspent parry window. */
    public boolean inParryWindow(long tick) {
        return !parryUsed && tick <= parryEndTick;
    }

    /**
     * The same test, with the window shortened by how far off-axis the strike arrived — see
     * {@link #parryOffAxisPenalty}. {@code alignment} is {@code Facing.alignment(defender, attacker)}.
     *
     * <p>The window is measured from {@link #startTick}, so shrinking it moves the END inward: a
     * flanking strike must be answered in the first few ticks of the raise rather than any time in
     * the full window. That is what makes a parry off your shoulder a read and a parry to your front
     * a habit.
     */
    public boolean inParryWindow(long tick, float alignment)
    {
        if (parryUsed || tick > parryEndTick) return false;
        if (parryOffAxisPenalty <= 0f) return true;

        long span = parryEndTick - startTick;
        if (span <= 0L) return true;
        long effective = (long) (span * Facing.offAxisFactor(alignment, parryOffAxisPenalty, parryOffAxisFloor));
        return tick <= startTick + effective;
    }

    @Override
    public Component<EntityStore> clone()
    {
        GuardState c = new GuardState();
        c.startTick = this.startTick;
        c.parryEndTick = this.parryEndTick;
        c.expireTick = this.expireTick;
        c.coneHalfAngleDeg = this.coneHalfAngleDeg;
        c.parryOffAxisPenalty = this.parryOffAxisPenalty;
        c.parryOffAxisFloor = this.parryOffAxisFloor;
        c.damageMultiplier = this.damageMultiplier;
        c.parryDamageMultiplier = this.parryDamageMultiplier;
        c.reflectPercent = this.reflectPercent;
        c.staminaPerHit = this.staminaPerHit;
        c.parryUsed = this.parryUsed;
        c.spamStep = this.spamStep;
        c.blockSound = this.blockSound;
        c.blockParticle = this.blockParticle;
        c.parrySound = this.parrySound;
        c.parryParticle = this.parryParticle;
        c.breakSound = this.breakSound;
        c.blockSignal = this.blockSignal;
        c.parrySignal = this.parrySignal;
        c.breakSignal = this.breakSignal;
        return c;
    }
}
