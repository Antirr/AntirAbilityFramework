package me.antir.abilityframework.components;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.AbilityFrameworkPlugin;
import me.antir.abilityframework.util.VelocityUtil;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * A body being DRAGGED toward something, on a deadline — the engine's own ability pull, re-derived.
 *
 * <p>The engine ships exactly this in {@code com.hypixel.hytale.builtin.abilities}: a
 * {@code PullEntityAbility} interaction hangs a {@code PulledByAbility} component and
 * {@code AbilityPullSystem} drags the victim in. No shipped Hytale content uses any of it, so it has
 * never been tuned in anger, and its pull cannot be reached from an ability anyway: it is attached by
 * an INTERACTION on a hit, where a sweep needs to claim whatever it found. This is that mechanism on
 * this side of the fence, with the same dials and the corrections — see {@link VelocityUtil#pullStep}
 * for the arithmetic the engine's version gets wrong.
 *
 * <h2>A pull is not a field, and not a shove either</h2>
 * The three ways to move a body answer three different questions:
 *
 * <ul>
 *   <li>An IMPULSE ({@code ApplyVelocity}, {@code Knockback}) — "be pushed, now". One velocity,
 *       written once. Repeated on a pulse it builds a well out of nudges, which accumulates speed
 *       with nothing bounding it and never recaptures anything that escapes.</li>
 *   <li>A FIELD — "have THIS velocity while you are in here". A target speed with a bounded
 *       approach, so occupants orbit or collapse and there is no moment they are supposed to
 *       arrive.</li>
 *   <li>This — "be THERE in {@link #remaining} seconds, from wherever you are". The speed is solved
 *       every tick from the distance that is left and the time that is left, so arrival does not
 *       depend on range, on mass, or on knockback resistance.</li>
 * </ul>
 *
 * <p>That last property is the whole reason to prefer a pull for a capture: a boss at forty blocks
 * and a chicken at four land on the same beat, so an animation, a follow-up hit or a domain that
 * opens on arrival stays in time with the drag instead of drifting per victim.
 *
 * <h2>The anchor is an ENTITY, deliberately</h2>
 * {@link #anchor} is a reference rather than a point, and the destination is re-read every tick. A
 * well carried by a moving orb therefore keeps dragging toward the orb rather than toward where the
 * orb was when the sweep found the victim, and an orb thrown while it holds a catch takes the catch
 * with it. An anchor that stops existing ends the pull on the next tick.
 *
 * <h2>Three clocks, and they are not the same clock</h2>
 * {@link #delay} is the hooked pause before the drag rips, {@link #remaining} is the drag's own
 * deadline, and {@link #timeout} is how long the whole thing may live. The third exists because
 * arrival is not guaranteed: a victim wedged in terrain, a pull fighting a second pull, or an anchor
 * that walked away would otherwise hold a body forever. {@link VelocityUtil#PULL_TIMEOUT} is the
 * multiplier the engine uses and the one used here.
 *
 * <p><b>All three time the DRAG, and none of them is a lifetime for the claim.</b> They run while the
 * pull is dragging and freeze while it is {@link #holding}, which is not a refinement — it is the
 * difference between a well that holds and one that drops its catch on a timer. Ticking them down
 * over a body that had already arrived meant the lease expired underneath it and the victim,
 * weightless one tick and abandoned the next, simply fell out of the air.
 *
 * <h2>The band is a second clock at a radius, and the deadline only ever comes CLOSER</h2>
 * {@link #inner} splits the claim into two strengths: outside it the drag solves against {@link #time},
 * inside it against {@link #innerTime}, which is the shorter of the two. That is the whole of how a
 * well bites harder near its centre, and it is a per-TICK read rather than a second sweep, so the
 * boundary is where the author put it rather than wherever the pulse happened to sample.
 *
 * <p>It is expressed as a clock and not as a force because a pull has no force to author: the speed
 * is whatever the geometry needs to meet the deadline. "Pull harder" is "arrive sooner", and the two
 * are the same sentence.
 *
 * <p>Crossing in tightens the live deadline (the driver clamps {@link #remaining} to the band's
 * clock) and crossing back out does not loosen it, which is what keeps the band clear of the trap in
 * {@code Pull}'s rearm note: a deadline that can be pushed back hands the solve a shrunken gap
 * against a full clock, and that is the exponential crawl. Monotone tightening cannot do that.
 *
 * <h2>No NpcScale, unlike the impulse verbs</h2>
 * Those {@code Add} a velocity with no config, which is the one combination
 * {@code Role.processAddVelocityInstruction} runs through {@code preScaleKnockback} — so they hand an
 * NPC about a twenty-third of their horizontal and need the correction. A pull {@code Set}s, and
 * {@code processSetVelocityInstruction} never pre-scales, so a pulled mob gets exactly what it was
 * written. Carrying the dial here anyway would be a number that multiplies nothing, and it was worse
 * than useless while it was doing the multiplying: ×23 on the horizontal with the vertical untouched
 * is a mob crossing the whole well in two ticks and then sitting there, which is what "they teleport
 * closer at the start and the lift does nothing" was.
 *
 * <p>Session-only, like {@link FlightGrant}, and for the same reason: every deadline is an absolute
 * count of seconds against a live world, and a pull restored from disk is a drag toward an anchor
 * that no longer means anything.
 */
public final class PulledBy implements Component<EntityStore>
{
    // ======================== DESTINATION ========================
    /** Whoever is doing the pulling. Null or invalid ends the pull on the next tick. */
    @Nullable
    public Ref<EntityStore> anchor;

    /**
     * A fixed destination instead of {@link #anchor}, for a pull toward a SPOT (a blink along the look).
     * Read only while {@code anchor} is null; {@link #up} is still added on top.
     */
    @Nullable
    public Vector3d point;

    /**
     * How far above the anchor's feet the pull aims.
     *
     * <p>A transform sits at the feet, so a pull aimed at the origin drags its catch into the floor
     * the anchor is standing on. For a construct hanging in the air that is exactly right and this
     * stays zero; for a pull toward a person, about 1.4 is their chest.
     */
    public double up;

    // ======================== SHAPE ========================
    /**
     * Bow height in blocks at the range the pull started from, or 0 for a straight drag.
     *
     * <p>The only thing in here that bends the path, and it bends the AIM: the pull steers at a point
     * above the destination and eases that point down on approach, so what is flown is still one
     * vector at one speed. Nothing else treats the vertical as its own problem — see
     * {@link VelocityUtil#pullVelocity} for the two dials that used to and what they cost.
     */
    public float arc;

    /** Distance from the anchor the pull lets go at, measured to the victim's own edge. */
    public float stopRange = 1.5f;

    /**
     * Least speed the drag runs at, in blocks per second, or 0 to let the solve alone.
     *
     * <p>The deadline solve makes speed proportional to the gap, which is right at range and wrong up
     * close: half a block out over a one-second clock is half a block a second, and gravity is not
     * half a block a second. A well without a floor therefore catches things at distance and cannot
     * keep them, which reads as the pull going soft exactly when it should bite.
     *
     * <p>Applied before the brake, so it raises the CRUISE and never the landing.
     */
    public float minSpeed;

    /**
     * Ceiling on the travel speed in blocks per second, or 0 for {@link VelocityUtil#MAX_PULL_SPEED}.
     *
     * <p>The deadline is what makes a pull a pull, and a cap is the one thing that can break it — so
     * when the two disagree the CLOCK gives way: the drag runs at the cap, misses its arrival, and
     * ends on the timeout. That trade is worth having anyway, because a deadline short enough to
     * matter over forty blocks is a speed high enough to read as a teleport over four, and the cap is
     * the only way to say "however urgent this is, I still want to see it happen".
     */
    public float maxSpeed;

    /**
     * The horizontal distance the pull began at, seeded on the first tick that actually drags.
     *
     * <p>On the first DRAG rather than at attach time, because a pull with a delay spends that delay
     * hooked and the victim can be moved by something else meanwhile. The arc is a fraction of this,
     * so seeding it early makes a delayed pull bow by the wrong amount.
     */
    public double initialDistance;

    /**
     * Seconds the drag takes to wind up from rest to its cap, or 0 to start at full speed.
     *
     * <p>The deadline solve hands a body its whole speed on the first tick, so a short clock takes a
     * standing mob from nothing to fourteen blocks a second between two frames, which reads as a
     * teleport rather than a drag. This bounds how fast the speed may RISE, not what it may reach:
     * the solve keeps its deadline by asking for a little more once the ramp has caught up.
     */
    public float ease;

    /**
     * How far up the {@link #ease} ramp this drag has got, in blocks a second, or negative before the
     * first tick that drags. Seeded from the body's own speed, so something already flying is not
     * braked down to the bottom of a ramp it does not need.
     */
    public double ceiling = -1.0;

    // ======================== THE INNER BAND ========================
    /**
     * Radius of the harder band around the anchor, in blocks, or 0 for one strength everywhere.
     *
     * <p>Measured from the anchor's ORIGIN rather than from {@link #up}'s aim point, so it is exactly
     * the circle a sweep of the same radius would draw. That is the whole point of the number: an
     * author writes the same figure here and on the damage query and gets one boundary, not two that
     * drift apart the moment somebody offsets the aim.
     *
     * <p>Wants to sit well outside {@link #stopRange}, or the band is inside the release point and
     * the victim is let go before ever reaching it.
     */
    public float inner;

    /**
     * The drag clock inside {@link #inner}, in seconds. Meaningless when {@code inner} is 0.
     *
     * <p>Shorter than {@link #time}, and the verb refuses anything else: the band exists to bite, and
     * a band that solved against a longer clock would be a well whose grip went soft as you got
     * closer, which is the failure the floor under {@link #minSpeed} was added to prevent.
     */
    public float innerTime;

    /** Speed ceiling inside the band, or 0 to keep {@link #maxSpeed}. */
    public float innerMaxSpeed;

    /** Speed floor inside the band, or 0 to keep {@link #minSpeed}. */
    public float innerMinSpeed;

    // ======================== CLOCKS ========================
    /** Seconds still to wait before the drag rips. Counted down while the victim is merely hooked. */
    public float delay;

    /**
     * The authored drag time, kept so a hold can recharge {@link #remaining} from it.
     *
     * <p>A held catch that sags back out of range is starting a NEW drag, and starting it on the
     * dregs of the last one would solve against almost no time at all — which asks for the whole gap
     * in one tick and reads as a snap. Recharging while holding means every re-capture is as strong
     * as the first, which is what a well is supposed to feel like.
     */
    public float time;

    /** Seconds of drag left. The pull solves its speed against this, so it is the strength dial. */
    public float remaining;

    /** Seconds the whole pull may still live, delay included. See the class note. */
    public float timeout;

    /**
     * Whether the last tick found the victim already close enough, so nothing was written.
     *
     * <p>Two things read it. The system keeps the lease instead of dropping it, so a body that drifts
     * out of the stop range is caught again on the NEXT TICK rather than on the next sweep — the
     * difference between a hold and a bob, since half a second of unopposed gravity between beats is
     * several blocks. And a rearm treats a holding pull as fair game for a fresh clock, where it
     * leaves a pull that is mid-drag alone: restarting a live drag is what flattens its speed profile,
     * and a pull that is not dragging has no profile to flatten.
     */
    public boolean holding;

    // ======================== POLICY ========================
    /**
     * Whether letting go also zeroes the victim's velocity.
     *
     * <p>The engine's does, unconditionally. Here it is a switch because the corrected pull actually
     * CONVERGES — the speed it solves for falls to nothing as the gap closes, so there is little left
     * to cancel, and a zeroing cancels the victim's fall as well as the drag. On means a catch hangs
     * at the anchor; off means it is handed back to gravity the moment the drag lets go.
     */
    public boolean stopOnRelease = true;

    public static ComponentType<EntityStore, PulledBy> getComponentType() {
        return AbilityFrameworkPlugin.pulledByType();
    }

    /** The drag clock in force at this distance from the anchor, in seconds. */
    public float timeAt(double distance) {
        return this.inner > 0.0f && distance <= this.inner ? this.innerTime : this.time;
    }

    /** The speed ceiling in force at this distance from the anchor, or 0 for the pull's own maximum. */
    public float maxSpeedAt(double distance)
    {
        if (this.inner > 0.0f && distance <= this.inner && this.innerMaxSpeed > 0.0f)
            return this.innerMaxSpeed;
        return this.maxSpeed;
    }

    /** The speed floor in force at this distance from the anchor, or 0 for none. */
    public float minSpeedAt(double distance)
    {
        if (this.inner > 0.0f && distance <= this.inner && this.innerMinSpeed > 0.0f)
            return this.innerMinSpeed;
        return this.minSpeed;
    }

    @Override
    public Component<EntityStore> clone()
    {
        PulledBy copy = new PulledBy();
        copy.anchor = this.anchor;
        copy.point = this.point != null ? new Vector3d(this.point) : null;
        copy.up = this.up;
        copy.arc = this.arc;
        copy.stopRange = this.stopRange;
        copy.minSpeed = this.minSpeed;
        copy.maxSpeed = this.maxSpeed;
        copy.initialDistance = this.initialDistance;
        copy.ease = this.ease;
        copy.ceiling = this.ceiling;
        copy.inner = this.inner;
        copy.innerTime = this.innerTime;
        copy.innerMaxSpeed = this.innerMaxSpeed;
        copy.innerMinSpeed = this.innerMinSpeed;
        copy.delay = this.delay;
        copy.time = this.time;
        copy.remaining = this.remaining;
        copy.timeout = this.timeout;
        copy.holding = this.holding;
        copy.stopOnRelease = this.stopOnRelease;
        return copy;
    }
}
