package me.antir.abilityframework.util;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.knockback.KnockbackComponent;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.modules.physics.util.PhysicsConstants;
import com.hypixel.hytale.server.core.modules.projectile.config.StandardPhysicsProvider;
import com.hypixel.hytale.server.core.modules.splitvelocity.SplitVelocity;
import com.hypixel.hytale.server.core.modules.splitvelocity.VelocityConfig;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import com.hypixel.hytale.server.npc.movement.controllers.MotionController;
import com.hypixel.hytale.server.npc.movement.controllers.MotionControllerBase;
import com.hypixel.hytale.server.npc.role.Role;
import me.antir.abilityframework.systems.MovementSystems;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * The one place in the framework that knows how to write an entity's motion, so every verb and every
 * lease that moves something moves it by the same rules.
 *
 * <p>This arrived as a content plugin's helper, written to make one gravity well behave, and it is
 * here because none of what it knows is that well's business: which seam an entity's velocity is
 * drained by, and what each seam silently multiplies on the way, are facts about the engine. A verb
 * that learns them privately learns them the same way this one did, which was by shipping the bug
 * first. {@code ApplyVelocity}, {@code Knockback} and {@code Explosion} still each write velocity
 * inline; this is the seam they should move onto.
 *
 * <h2>There are THREE motion seams, not one, and they disagree about everything</h2>
 * A {@code Velocity} instruction is drained by whichever of three systems claims the entity, and
 * each drains it somewhere completely different. This is the single most important fact in here,
 * and getting it wrong produced every bug the first cut of these verbs had:
 *
 * <table>
 *   <tr><th>Entity</th><th>Drained by</th><th>Where it lands</th><th>Readable back?</th></tr>
 *   <tr><td>Player</td><td>{@code PlayerVelocityInstructionSystem}</td>
 *       <td>A {@code ChangeVelocity} packet; the CLIENT simulates</td>
 *       <td>Yes — {@code getClientVelocity()}, reported back each tick</td></tr>
 *   <tr><td>NPC</td><td>{@code NPCVelocityInstructionSystem}</td>
 *       <td>{@code Role} → {@code MotionControllerBase.externalVelocity}</td>
 *       <td>Only through the motion controller — see {@link #current}</td></tr>
 *   <tr><td>Anything else</td><td>{@code GenericVelocityInstructionSystem}</td>
 *       <td>The {@code Velocity} component itself</td>
 *       <td>Yes — {@code getVelocity()}</td></tr>
 * </table>
 *
 * <p>The player and NPC systems both run BEFORE the generic one and both CLEAR the instruction list,
 * so for those two {@code Velocity.getVelocity()} is never written and reads whatever it last held —
 * usually zero, forever. Any closed loop that steers by reading it is therefore an open-loop
 * INTEGRATOR on players and NPCs: the error never shrinks, so the correction is applied at full
 * strength every single beat and the victim accelerates without bound. That is what made a
 * gravity well fling NPCs into the sky and out of the world.
 *
 * <h2>An NPC's horizontal is attenuated about 23×, and its vertical is not — but only on ONE path</h2>
 * {@code Role.processAddVelocityInstruction} runs an incoming velocity through
 * {@code MotionControllerBase.preScaleKnockback}, which does
 * {@code (x * horzMul, y, z * horzMul)} where {@code horzMul = 0.18 * movementSettings.velocityResistance}
 * — about {@value #NPC_HORIZONTAL_MUL} at the stock resistance of 0.242. Horizontal only; Y untouched.
 *
 * <p>So a shove authored as "22 blocks per second sideways" reaches an NPC as under one, while the
 * lift beside it arrives whole. That is why the first cut barely nudged mobs sideways while
 * launching them vertically, and it is the same asymmetry gen-4's {@code Knockback} answers with
 * {@code NpcScale}. {@link #NPC_HORIZONTAL} undoes it, horizontal only, for exactly the same reason
 * that verb scales only the horizontal: nothing on either path damps vertical, so correcting it too
 * would throw mobs several times higher than players off one number.
 *
 * <p><b>Two conditions, and missing either of them inverts the fix.</b> That pre-scale happens only
 * for an {@code Add}, and only when the instruction carries NO {@code VelocityConfig}:
 * {@code processSetVelocityInstruction} does not call it at all, and the {@code Add} path guards it
 * on {@code velocityConfig == null}. Correcting a write the engine never scaled multiplies its
 * horizontal by twenty-three and leaves its vertical alone, which does not read as "too fast
 * sideways" — it reads as <i>the lift is broken</i>. See {@link #attenuatesHorizontal}.
 *
 * <h2>Two more rules that are each a shipped bug elsewhere</h2>
 * <ul>
 *   <li>Velocity goes through {@link Velocity#addInstruction}, never {@code KnockbackComponent},
 *       whenever there is a choice. That path multiplies a config-less shove's horizontal by
 *       TWENTY-FIVE ({@code DamageSystems.HackKnockbackValues}), is a one-per-entity lease so two
 *       effects in a tick overwrite rather than compose, and is multiplied into by
 *       knockback-resistance systems.</li>
 *   <li>A {@code Set} carrying a resistance emits a bare zeroing instruction first. A config'd
 *       velocity only replaces the client's split-velocity overlay, so core motion — a long fall, a
 *       run-up — rides straight through it.</li>
 * </ul>
 */
public final class VelocityUtil
{
    /**
     * The engine's terminal velocity, and the ceiling every vertical write here is clamped to.
     *
     * <p>Vertical speed runs against {@code PhysicsConstants.GRAVITY_ACCELERATION} of 32, so a
     * launch of {@code v} rises {@code v²/64} blocks. At 130 that is two hundred and sixty blocks,
     * past anything an ability should reach by accident and inside what the protocol will carry.
     */
    public static final double TERMINAL = 130.0;

    /** What {@code MotionControllerBase} multiplies an NPC's horizontal by, at the stock resistance. */
    public static final double NPC_HORIZONTAL_MUL = 0.18 * 0.242;

    /**
     * The default horizontal correction for a non-player, undoing {@link #NPC_HORIZONTAL_MUL}.
     *
     * <p>A constant rather than a read, because the two numbers behind it are not reachable:
     * {@code MotionControllerBase.movementSettings} is protected and {@code knockbackScale} has a
     * public setter but no getter. A role that tunes either drifts from this, which is why every
     * verb here exposes {@code NpcScale} to override it — the same escape hatch, and the same
     * reason, as gen-4 {@code Knockback}'s.
     */
    public static final double NPC_HORIZONTAL = 1.0 / NPC_HORIZONTAL_MUL;

    private VelocityUtil() {} // Utility class

    /** Whether this entity's motion is the client's to report. */
    public static boolean isPlayer(ComponentAccessor<EntityStore> store, Ref<EntityStore> ref) {
        return store.getComponent(ref, Player.getComponentType()) != null;
    }

    /**
     * Whether this entity is currently FLYING, in which case its motion is nobody's to write.
     *
     * <p>A flying client is not simulating the velocities it is sent — it banks them and applies the
     * accumulated total the moment flight ends, which arrives as a single enormous launch seconds
     * after whatever caused it. A well that catches a flying player would be arming a bomb.
     *
     * <p>So every write here is skipped for a flying entity. Skipping rather than ending their
     * flight: what a field should do to somebody who has flight granted is the ABILITY's decision,
     * and a motion helper that cancelled a lease it does not own would be making it for them.
     */
    public static boolean isFlying(ComponentAccessor<EntityStore> store, Ref<EntityStore> ref) {
        return MovementSystems.Flight.isFlying(store, ref);
    }


    /**
     * What the entity is doing right now, from whichever of the three seams owns that answer.
     *
     * <p>Getting this right is what makes {@link #steer} a controller rather than an accelerator. A
     * zero vector when there is genuinely nothing to read — an entity with no motion seam at all is
     * not moving as far as anything here is concerned.
     */
    public static Vector3d current(ComponentAccessor<EntityStore> store, Ref<EntityStore> ref)
    {
        if (isPlayer(store, ref))
        {
            Velocity velocity = store.getComponent(ref, Velocity.getComponentType());
            Vector3d client = velocity == null ? null : velocity.getClientVelocity();
            return client == null ? new Vector3d() : new Vector3d(client);
        }

        // An NPC's instructions never reach the Velocity component — NPCVelocityInstructionSystem
        // drains them into the role's motion controller and clears the list before the generic
        // system runs. The external velocity is the part of its motion anything outside its own AI
        // contributed, which is precisely the part a field is steering.
        Vector3d external = npcVelocity(store, ref);
        if (external != null) return external;

        Velocity velocity = store.getComponent(ref, Velocity.getComponentType());
        Vector3d server = velocity == null ? null : velocity.getVelocity();
        return server == null ? new Vector3d() : new Vector3d(server);
    }

    /** The externally-imposed part of an NPC's motion, or null when this is not a role-driven NPC. */
    @Nullable
    private static Vector3d npcVelocity(ComponentAccessor<EntityStore> store, Ref<EntityStore> ref)
    {
        NPCComponent npc = store.getComponent(ref, NPCComponent.getComponentType());
        if (npc == null) return null;

        Role role = npc.getRole();
        if (role == null) return null;

        // An instanceof rather than an interface call, because getExternalVelocity is on the base
        // class and not on MotionController. A controller that is not a MotionControllerBase is one
        // this package has never seen; treating it as unreadable is safer than assuming zero.
        MotionController controller = role.getActiveMotionController();
        return controller instanceof MotionControllerBase base ? new Vector3d(base.getExternalVelocity()) : null;
    }

    /**
     * Whether an entity's horizontal is attenuated on the way in, and so needs correcting.
     *
     * <p>Mirrors {@code Role}'s two entry points exactly, and they do NOT agree — which is the whole
     * reason this takes a type:
     *
     * <ul>
     *   <li>{@code processAddVelocityInstruction} calls {@code preScaleKnockback} — the 0.044
     *       horizontal — and only when {@code velocityConfig == null}.</li>
     *   <li>{@code processSetVelocityInstruction} never calls it at all. A {@code Set} reaches an
     *       NPC's motion controller WHOLE, on both axes.</li>
     * </ul>
     *
     * <p>So a correction applied to a {@code Set} is not a correction, it is a twenty-three times
     * horizontal overshoot with the vertical left alone — a mob yanked sideways past whatever was
     * pulling it while the lift beside it looks feeble. That is what this used to do, and it is the
     * loudest thing wrong with the vertical on the pull: not that the lift was small, but that the
     * horizontal beside it was enormous.
     *
     * <p>{@code SplitVelocity.SHOULD_MODIFY_VELOCITY} is deliberately NOT part of the test any more.
     * It chooses which buffer the controller drops the velocity into ({@code externalVelocity} versus
     * the decaying {@code appliedVelocities} list); it has nothing to do with whether the horizontal
     * was scaled, and reading it as though it did is what produced the old rule.
     */
    public static boolean attenuatesHorizontal(ComponentAccessor<EntityStore> store, Ref<EntityStore> ref,
                                               @Nullable VelocityConfig resistance, ChangeVelocityType type)
    {
        if (type != ChangeVelocityType.Add) return false;
        if (resistance != null) return false;
        if (isPlayer(store, ref)) return false;

        return store.getComponent(ref, NPCComponent.getComponentType()) != null;
    }

    /**
     * Applies one velocity instruction, by whatever seam this entity actually has.
     *
     * @param npcScale horizontal correction for a role-driven NPC, or 0 to use {@link #NPC_HORIZONTAL}
     * @return whether anything was moved
     */
    public static boolean apply(ComponentAccessor<EntityStore> store, Ref<EntityStore> ref, Vector3d velocity,
                                ChangeVelocityType type, @Nullable VelocityConfig resistance,
                                double npcScale, long tick)
    {
        // Banked by the client and paid out all at once when flight ends. See isFlying.
        if (isFlying(store, ref)) return false;

        Vector3d write = new Vector3d(velocity);
        if (attenuatesHorizontal(store, ref, resistance, type))
        {
            double gain = npcScale > 0.0 ? npcScale : NPC_HORIZONTAL;
            write.x *= gain;
            write.z *= gain;
        }

        Velocity physics = store.getComponent(ref, Velocity.getComponentType());
        if (physics != null)
        {
            // Queued in order and drained in order, so the zeroing lands before the launch rather
            // than racing it. See rule 2 in the class note.
            if (type == ChangeVelocityType.Set && resistance != null)
                physics.addInstruction(new Vector3d(), null, ChangeVelocityType.Set);

            physics.addInstruction(write, resistance, type);
            return true;
        }

        // A hard Set on something the projectile module drives goes to its force provider, which is
        // the seam that actually decides where such a thing is next tick — instructing a component
        // it does not read would be a write nothing acts on.
        StandardPhysicsProvider provider = store.getComponent(ref, StandardPhysicsProvider.getComponentType());
        if (provider != null && type == ChangeVelocityType.Set)
        {
            provider.getForceProviderStandardState().nextTickVelocity.set(write);
            if (provider.getState() != StandardPhysicsProvider.STATE.ACTIVE)
                provider.setState(StandardPhysicsProvider.STATE.ACTIVE);
            return true;
        }

        // Nothing the physics module simulates. The lease is the only remaining way to move it.
        KnockbackComponent knockback = me.antir.abilityframework.components.PendingAttach.attach(
            store, ref, KnockbackComponent.getComponentType(), KnockbackComponent::new, tick);
        if (knockback == null) return false;

        // And the lease has a scaling of its own, in the other direction from the NPC one:
        // DamageSystems.HackKnockbackValues multiplies x and z by TWENTY-FIVE on its way out, on a
        // condition (config == null || SHOULD_MODIFY_VELOCITY) that the default of that flag makes
        // unconditional. Undone here, so a number written to this branch means the same thing it
        // means on every other one.
        //
        // This used to be left alone with a note saying the numbers would not match. That is fine
        // for a shove, which is one write; it is not fine for a PULL, which writes every tick and
        // solves against the distance it did not expect to have covered — twenty-five times the
        // horizontal does not read as "too strong", it reads as the victim teleporting.
        Vector3d lease = new Vector3d(velocity);
        if (resistance == null || SplitVelocity.SHOULD_MODIFY_VELOCITY)
        {
            lease.x /= DamageSystems.HackKnockbackValues.PLAYER_KNOCKBACK_SCALE;
            lease.z /= DamageSystems.HackKnockbackValues.PLAYER_KNOCKBACK_SCALE;
        }

        knockback.setVelocity(lease);
        knockback.setVelocityType(type);
        knockback.setVelocityConfig(resistance);
        knockback.setDuration(0.0f);
        knockback.setTimer(0.0f);
        return true;
    }

    /**
     * Steers an entity toward a target velocity, moving it by at most {@code accel * seconds}.
     *
     * <p>The tether primitive, and the reason the levitation lease and the domain field feel like
     * forces rather than like repeated shoves. Read what it is doing, take the difference from what
     * it should be doing, hand back a BOUNDED correction as an {@code Add}.
     *
     * <p>Everything depends on {@link #current} being a real reading. Steering against a signal that
     * is always zero does not degrade gracefully — it turns into an accelerator, because the error
     * never shrinks and the full correction is applied every beat forever. The clamp bounds one
     * beat, not the sum of them.
     *
     * <p>{@code steerY} is separate because leaving the vertical axis alone has to be expressible: a
     * field that always steered Y would cancel gravity for every body it touched, so pulling
     * somebody sideways would turn them into a hoverer as a side effect.
     *
     * @return whether a correction was actually applied
     */
    public static boolean steer(ComponentAccessor<EntityStore> store, Ref<EntityStore> ref,
                                Vector3d target, boolean steerY, double accel, double seconds,
                                double npcScale, long tick)
    {
        Vector3d have = current(store, ref);

        double dx = target.x - have.x;
        double dy = steerY ? target.y - have.y : 0.0;
        double dz = target.z - have.z;

        double magnitude = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (magnitude < 1.0e-4) return false;

        double budget = accel * seconds;
        if (budget <= 0.0) return false;

        if (magnitude > budget)
        {
            double scale = budget / magnitude;
            dx *= scale;
            dy *= scale;
            dz *= scale;
        }

        if (dy > TERMINAL) dy = TERMINAL;
        else if (dy < -TERMINAL) dy = -TERMINAL;

        return apply(store, ref, new Vector3d(dx, dy, dz), ChangeVelocityType.Add, null, npcScale, tick);
    }

    // ======================== PULLING ========================
    //
    // A pull is not a field, and steer() cannot express one. steer() matches a target VELOCITY with
    // a bounded acceleration, which is what a well wants: an occupant orbits or collapses and there
    // is no moment it is supposed to arrive. A pull is the opposite question — "be here in 0.4
    // seconds, from wherever you are" — and answering it means solving for the speed rather than
    // authoring one.
    //
    // The consequence is the point: because the speed is recomputed every tick from the distance
    // that is LEFT and the time that is LEFT, arrival time does not depend on range, and it does not
    // depend on how heavy or how knockback-resistant the victim is. A boss and a chicken at four
    // blocks and at forty all land on the same beat, so an animation or a follow-up timed against
    // the pull stays timed. Authoring a speed instead makes every one of those a different arrival.
    //
    // Modelled on the engine's own AbilityPullSystem, which is the only shipped code that solves
    // this and which no shipped content uses — so these numbers are its reasoning, re-derived here
    // rather than inherited, and the tests beside them are ours.

    /** Hard ceiling on a pull's speed, so a solve against a tiny remaining time cannot go silly. */
    public static final double MAX_PULL_SPEED = 60.0;

    /**
     * How far out from its stopping point a pull starts slowing down, in blocks.
     *
     * <p>Not authorable, because it is not a taste: a drag that is still at full speed when it lets go
     * hands the victim that speed to carry, and the two ways that can end — frozen by the release
     * zeroing, or sailing on past the anchor to be caught again by the next sweep — are the two things
     * a well most often gets accused of. A block and a half is long enough to read as settling and
     * short enough that it costs a long pull almost nothing.
     */
    public static final double PULL_BRAKE = 1.5;

    /**
     * How much longer than its pull time a pull may live before it gives up, as a multiplier.
     *
     * <p>A pull that never reaches its stop range — the victim is wedged, the caster walked away,
     * something else is writing the same motion seam — has to end anyway. Without this the only way
     * out is arrival, and a body that cannot arrive is held forever.
     */
    public static final double PULL_TIMEOUT = 1.5;

    /**
     * The speed that lands a victim at the caster exactly as the clock runs out.
     *
     * <p>{@code max(dt, remaining)} rather than {@code remaining} is what keeps the last tick finite:
     * as the deadline arrives the remaining time goes to zero, and dividing by it would ask for an
     * infinite speed to cover whatever distance is still left.
     *
     * @param distance  how far there is still to COVER — the gap to the stopping point, not the range
     *                  to the destination. Solving against the full range makes the pull arrive
     *                  early, since it lets go a stop-range short of what it solved for.
     * @param remaining seconds left on the pull, AFTER this tick's decrement
     * @param dt        the tick length
     */
    public static double pullSpeed(double distance, double remaining, double dt)
    {
        double window = Math.max(dt, remaining);
        return Math.min(MAX_PULL_SPEED, distance / window);
    }

    /**
     * The largest step that cannot overshoot the stopping point this tick — exactly the gap that is
     * left, and no more.
     *
     * <p><b>Not half of it.</b> The engine's {@code AbilityPullSystem} clamps to
     * {@code (distance - stop) / dt * 0.5}, and that halving quietly defeats the deadline solve it
     * sits next to: once the clock runs out the step clamp is the only limit left, and halving the
     * remaining gap every tick converges on the stop range without ever reaching it. Simulated, a
     * four-block pull authored at 0.4 seconds takes 2.8 and a forty-block one takes 3.35 — so the
     * arrival its own documentation promises ("far victims arrive as fast as near ones") is not what
     * it does, and the only thing that ends such a pull is the timeout.
     *
     * <p>The clamp is there to stop the victim being carried PAST the caster and yanked back, and
     * the full gap does that on its own: land on the stop range and the next tick ends the pull.
     */
    public static double pullStep(double distance, double stopDistance, double dt)
    {
        if (dt <= 0.0) return 0.0;
        return Math.max(0.0, (distance - stopDistance) / dt);
    }

    /**
     * How far above the caster's feet the pull should aim, given how far there is still to go.
     *
     * <p>A pull aimed straight at the feet drags its victim along the ground and into the face of
     * every block between here and there. Bowing the path upward lifts them over a lip and eases
     * back down on approach, so the arc is proportional to the distance REMAINING rather than fixed.
     *
     * <p>Capped at half the remaining horizontal distance as well, so a victim already almost there
     * is not thrown upward by a bow that has become taller than the trip is long.
     *
     * @param arc             the full bow height, in blocks, at the range the pull started from
     * @param horizontal      horizontal distance still to go
     * @param initialDistance the horizontal distance the pull began at
     */
    public static double pullArc(double arc, double horizontal, double initialDistance) {
        return pullArc(arc, horizontal, initialDistance, 0.0);
    }

    /**
     * The same bow, spent against the height the victim ALREADY has.
     *
     * <p>The bow exists to clear whatever is between here and there. A victim who is above the
     * destination is already over it, so bowing them further up is buying clearance twice and paying
     * for it out of the drag: the aim tilts skyward, the horizontal share of the solved speed drops,
     * and a body being dragged DOWN off a roof climbs first and then falls, which reads as the pull
     * fighting itself.
     *
     * <p>Subtracted rather than scaled, because the two are the same quantity. Two blocks of height
     * already held is two blocks of bow that no longer has to be bought, and a victim {@code arc}
     * blocks up gets no bow at all.
     *
     * @param above how far the victim is ABOVE the destination, in blocks; zero or less at or below it
     */
    public static double pullArc(double arc, double horizontal, double initialDistance, double above)
    {
        if (arc <= 0.0 || initialDistance <= 0.0) return 0.0;

        double remainingArc = above > 0.0 ? arc - above : arc;
        if (remainingArc <= 0.0) return 0.0;

        double fraction = Math.min(1.0, horizontal / initialDistance);
        return Math.min(remainingArc * fraction, horizontal * 0.5);
    }

    /**
     * The velocity that carries a body along ONE aim, at one speed.
     *
     * <p>The pull's whole motion, and the reason it is a single function: the vertical is not a
     * separate problem with separate dials, it is the third component of the direction to the
     * destination. Speed is applied to the unit aim, so the axes keep their ratio exactly — go twice
     * as high as you go north, and you arrive going twice as fast up as north, all the way in.
     *
     * <p>Everything that tried to treat the vertical on its own is gone, and each of them read as
     * "floaty" in a different way. A tick of gravity paid back on every climb was measured against the
     * CLIENT's simulation and is simply wrong for an NPC: {@code MotionControllerWalk}'s force-push
     * paths fly {@code externalVelocity * dt} whole and then fold gravity into the STORED vertical,
     * which the next tick's write overwrites — so the payback was never replacing anything, it was
     * adding about a block a second of climb, forever. A floor on the vertical for a grounded victim
     * was the same mistake with a bigger number.
     *
     * <p>{@code arc} is the one thing that still bends the aim, and it bends the AIM rather than the
     * result: the pull steers at a point above the destination, and the velocity it then produces is
     * still one vector at one speed pointing at that new point. A file that wants a straight drag
     * writes zero and gets a straight line.
     *
     * @param toward          offset from the victim to the destination, which this does not modify
     * @param initialDistance the horizontal distance the pull began at, for the arc
     */
    public static Vector3d pullVelocity(Vector3d toward, double speed, double arc, double initialDistance)
    {
        Vector3d aim = new Vector3d(toward);

        // Height the victim already holds is height the bow does not have to buy — see pullArc.
        double horizontal = Math.sqrt(aim.x * aim.x + aim.z * aim.z);
        aim.y += pullArc(arc, horizontal, initialDistance, -aim.y);

        double length = aim.length();
        if (length < 1.0e-6) return new Vector3d();

        aim.mul(speed / length);
        return clamp(aim, TERMINAL);
    }

    /**
     * How much of a body's own size stands between its origin and whatever it is being pulled to.
     *
     * <p>One radius, the same in every direction, and that is a correction: this briefly took the
     * direction of travel and charged the victim's whole HEIGHT for a drag that was heading upward,
     * on the reasoning that a box is anchored at the feet and the head therefore arrives first. The
     * reasoning is true and the consequence was not worth it. A person is 1.8 tall against 0.8 wide,
     * so a well holding at 1.6 stopped pulling anything 2.0 away sideways but 3.4 away upward — and
     * what that looks like from inside the game is a well that grabs you, drags you in, and then
     * lets go of the vertical while it is still hauling on the horizontal. "It stops pulling them in
     * y when they get close enough" is exactly that number.
     *
     * <p>So the stop is a SPHERE. An author who wants a body's head closer than its feet can say so
     * with the destination offset ({@code Up}); nothing else here gets to make that decision on their
     * behalf, and the axes stay interchangeable everywhere it matters.
     */
    public static double pullExtent(double width, double depth) {
        return Math.max(width, depth) * 0.5;
    }

    /**
     * What the victim's own simulation will take off a written vertical before it flies it, in blocks
     * per second, so the vector that ARRIVES is the vector that was solved.
     *
     * <p>This is not a vertical dial and it is not a second mechanism beside the drag. The pull solves
     * one vector with the three axes in a fixed ratio; the seam it is handed to then alters that
     * vector before anything moves, and what comes out the other side is no longer the ratio that was
     * solved. Cancelling a known distortion is how you get ONE vector delivered, not how you break it.
     *
     * <h2>And the distortion is different on each seam, which is why this reads the entity</h2>
     * <ul>
     *   <li><b>A player</b> is handed a {@code ChangeVelocity} packet and the CLIENT simulates gravity
     *       on top of it, so a tick of falling comes off every write: about 1.07 blocks a second at
     *       thirty ticks. On a shallow drag whose vertical share is two or three, that is a third of
     *       the climb gone, every tick, which is exactly what "the vertical feels weak and slow"
     *       describes — and the horizontal has no equivalent, so the ratio tilts flat.</li>
     *   <li><b>A role-driven NPC</b> loses nothing. {@code MotionControllerWalk.applyLegacyForcePush}
     *       sets {@code translation = externalVelocity * dt} BEFORE folding gravity into the stored
     *       vertical, and {@code dampExternalVelocity} runs after the move and touches only x and z —
     *       so every one of those is applied to a value the next tick's {@code Set} overwrites.
     *       Compensating there adds about a block a second of free climb forever, which is what made
     *       mobs float when this was applied to everything.</li>
     * </ul>
     */
    public static double gravityBleed(ComponentAccessor<EntityStore> store, Ref<EntityStore> ref, double dt)
    {
        if (dt <= 0.0) return 0.0;

        // The NPC controller flies what it is given and folds gravity into the leftovers; only a
        // client-simulated body pays for it up front.
        if (store.getComponent(ref, NPCComponent.getComponentType()) != null) return 0.0;

        return PhysicsConstants.GRAVITY_ACCELERATION * dt;
    }

    /**
     * How much of the solved speed survives, this close to the stop.
     *
     * <p>A pull without this runs at full speed right up to its stopping point and is then simply cut
     * off, which leaves the victim carrying whatever the last tick wrote. With {@code Stop} on that is
     * a body frozen in mid-air; with it off the body keeps sailing, overshoots, is caught by the next
     * sweep and dragged back. Both read as floating, for the same reason: the drag never actually
     * SLOWED, it stopped being applied.
     *
     * <p>{@code sqrt} rather than a straight ratio because that is constant deceleration: the speed
     * comes off evenly over the braking distance instead of hanging near full until the last moment.
     * It applies to the whole vector, so a body arriving from above slows exactly as one arriving from
     * the side does.
     */
    public static double pullBrake(double gap, double brake)
    {
        if (brake <= 0.0 || gap >= brake) return 1.0;
        if (gap <= 0.0) return 0.0;

        return Math.sqrt(gap / brake);
    }

    /**
     * Where a pull lets go, measured to the victim's own edge rather than to its origin.
     *
     * <p>A bounding box is anchored at the feet, so a big entity's origin reaching the stop range
     * means its BODY is already inside the caster. Adding the extent is what makes "stops at arm's
     * length" mean the same thing for a boss and for a chicken. The same figure in every direction —
     * see {@link #pullExtent} for the version that did not, and what it cost.
     */
    public static double pullStopDistance(ComponentAccessor<EntityStore> store, Ref<EntityStore> ref,
                                          double stopRange)
    {
        BoundingBox box = store.getComponent(ref, BoundingBox.getComponentType());
        if (box == null) return stopRange;

        Box shape = box.getBoundingBox();
        return stopRange + pullExtent(shape.width(), shape.depth());
    }

    /**
     * One tick of a pull: drag {@code ref} toward {@code destination}, arriving as the clock runs out.
     *
     * <p>A {@code Set} rather than the {@code Add} {@link #steer} uses, because a pull OWNS the
     * victim's motion for its duration — the whole guarantee is that arrival time does not depend on
     * what else the body was doing, and adding to a run-up would break exactly that. The caller is
     * responsible for ending the pull and for whatever zeroes the victim afterwards.
     *
     * <h2>One vector, one speed, three axes treated alike</h2>
     * There is nothing here that asks which way is up. {@link #pullVelocity} points the whole velocity
     * at the destination and the axes keep their ratio; {@link #pullStopDistance} is a sphere;
     * {@link #pullBrake} scales the vector rather than a component of it. Being dragged upward is the
     * same act as being dragged sideways, and every version of this that made it a second mechanism
     * — a vertical dial, a gravity payback, a direction-dependent stop — was reported as floating.
     *
     * @param remaining       seconds left after this tick
     * @param initialDistance the horizontal distance the pull began at, for the arc
     * @param arc             bow height in blocks, or 0 for a straight drag
     * @param maxSpeed        ceiling on the speed in blocks per second, or 0 for
     *                        {@link #MAX_PULL_SPEED}. A cap the geometry cannot meet makes the pull
     *                        miss its deadline rather than making it move faster: the clock gives
     *                        way, not the cap
     * @return whether the victim is still being pulled; false once it has arrived, at which point
     *         nothing was written and the caller should end the pull
     */
    public static Pulling pull(ComponentAccessor<EntityStore> store, Ref<EntityStore> ref,
                               Vector3d destination, double stopRange, double arc,
                               double minSpeed, double maxSpeed, double remaining,
                               double initialDistance, double dt, long tick)
    {
        TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
        if (transform == null) return Pulling.ENDED;

        Vector3d toward = new Vector3d(destination).sub(transform.getPosition());
        double distance = toward.length();
        if (distance < 1.0e-6) return Pulling.HOLDING;

        double stopDistance = pullStopDistance(store, ref, stopRange);
        double gap = distance - stopDistance;
        if (gap <= 0.0) return Pulling.HOLDING;

        // The gap, not the range: the pull lets go a stop-range short of the destination, so solving
        // against the full distance lands it early by exactly that much.
        double speed = pullSpeed(gap, remaining, dt);

        // The floor goes on BEFORE the step clamp and the brake, because it is a statement about how
        // hard the thing pulls and those two are statements about not overshooting. Without it the
        // solved speed is proportional to the gap, so a catch half a block out is drawn in at half a
        // block a second while gravity is taking it down at ten — the pull wins at range and loses
        // every time in the near field, which reads as a well that cannot hold what it caught.
        if (minSpeed > 0.0) speed = Math.max(speed, minSpeed);
        if (maxSpeed > 0.0) speed = Math.min(speed, maxSpeed);

        speed = Math.min(speed, pullStep(distance, stopDistance, dt));

        // Braked over the last stretch so the drag ENDS rather than being cut off at speed. See
        // pullBrake: a body that was still travelling when the pull let go either freezes where it
        // was or sails on past, and both of those are what "floaty" looks like from outside.
        speed *= pullBrake(gap, PULL_BRAKE);
        if (speed <= 0.0) return Pulling.HOLDING;

        Vector3d velocity = pullVelocity(toward, speed, arc, initialDistance);
        if (velocity.lengthSquared() < 1.0e-12) return Pulling.HOLDING;

        // Added after the vector is built, because it is not part of the aim: it replaces what this
        // particular seam is about to take off the vertical, so that what flies is the ratio that was
        // solved. Zero for an NPC, which loses nothing. See gravityBleed.
        velocity.y += gravityBleed(store, ref, dt);

        // No NPC correction, and that is not an omission: a Set is never pre-scaled on the way into a
        // motion controller, so correcting one writes twenty-three times the horizontal with the
        // vertical left alone. See attenuatesHorizontal, and PulledBy for what it looked like.
        return apply(store, ref, velocity, ChangeVelocityType.Set, null, 0.0, tick)
            ? Pulling.PULLED : Pulling.ENDED;
    }

    /**
     * What one tick of a pull did, and the middle one is the point.
     *
     * <p>A pull used to answer yes or no, so "it is inside the stop range" and "it cannot be moved at
     * all" came back as the same answer and both ended the drag. For a one-shot yank that is fine.
     * For a WELL it is the bob: the catch arrives, the lease is dropped, gravity has it for however
     * long is left until the next sweep, and then it is grabbed and hauled up again. Telling the two
     * apart lets a pull sit on its catch and resume the moment it drifts, which is a hold rather than
     * a cycle.
     */
    public enum Pulling
    {
        /** A velocity was written; the drag is running. */
        PULLED,

        /** Close enough, so nothing was written — but the claim stands and next tick will re-check. */
        HOLDING,

        /** This body cannot be pulled at all. The lease should come off. */
        ENDED
    }

    /** Shrinks a vector to {@code max} length if it is longer, in place. */
    public static Vector3d clamp(Vector3d velocity, double max)
    {
        if (max <= 0.0) return velocity;

        double length = velocity.length();
        if (length > max && length > 1.0e-9) velocity.mul(max / length);
        return velocity;
    }
}
