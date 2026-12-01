package me.antir.abilityframework.builtin.ability.data.actions.phase;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityRefs;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.movement.MovementProfile;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One segment of a held build-up. A multi-tier hold is several consecutive segments with the crossing
 * actions compiled in between; the authored {@code Steps} form is sugar for that.
 *
 * <ul>
 * <li>No {@code time} (or non-positive) means hold until release.</li>
 * <li>Crossing writes the tier reached to the ability's charge group ({@link ChargeGroups}), read as
 *     {@code $Charge}. The count outlives the press: a chain seeds from the standing count and skips
 *     the segments (and crossing actions) it already covers.</li>
 * <li>A chain followed by another instruction spends the count on every ending; a chain that is its
 *     whole move banks it. {@code "Bank"}/{@code "Spend"} override this inside bundles.</li>
 * <li>{@code "Decay"}: seconds one step survives. Re-armed by each crossing and by release;
 *     {@code AbilityDataSystems.Decay} runs the clock.</li>
 * <li>{@code "Into": "<held ref>"} writes the ladder onto a held entity; an empty ref falls back to the
 *     caster.</li>
 * <li>A {@link MovementProfile} applies for the whole chain. Exits this class cannot see (interrupt,
 *     unpaid upkeep, refusal) are cleaned up through {@code AbilityCast.movementSource}.</li>
 * </ul>
 *
 * <p>Fields below {@code interruptable} are stamped per chain by {@link ChargeChain}, compile time only.
 */
public final class Charge implements Parking
{
    /** Null or non-positive: hold until released. */
    @Nullable
    private final Value time;

    /** Whether letting go here continues the program or ends the cast. */
    private final boolean fireOnRelease;

    /** First segment of a chain: claims the charge subject (see {@link #claim}). */
    private final boolean resets;

    private final boolean interruptable;

    /** Where an early release resumes: past the whole chain, skipping unreached crossing actions. */
    private int exit;

    /**
     * Where a segment the standing charge already covers hands over: the next segment (or the exit
     * for the last). Unlike {@link #exit}, stepping over one tier skips that tier's crossing actions.
     */
    private int skip;

    /**
     * True when the hold authored {@code Steps}. A bare timed charge is a windup: it does not count,
     * cannot be seeded over, and leaves other chants' decay alone. A flag, not {@code tier == 0},
     * because a stepped chain's trailing hang is also tier 0 but does belong to the charge.
     */
    private boolean tiered;

    /** Whether running this chain consumes the build-up, or null to infer it from position. */
    @Nullable
    private Boolean spend;

    /**
     * 1-based tier of this segment; 0 for the trailing hang or any non-counting segment. A segment
     * skips when the standing count reaches it, and a crossing sets (not adds) the count to it.
     */
    private int tier;

    /** Seconds one step survives, or null for a charge that stands until spent. */
    @Nullable
    private Value decay;

    /** Held ref ({@code "Into"}) the ladder is written onto, or 0 for the caster. */
    private int into;

    /** The chain's readout description; nothing here reads it. */
    private ChargeShape shape = ChargeShape.NONE;

    @Nullable
    private MovementProfile movement;

    /**
     * The segment a completed hold leaves the chain from. Only it lifts the movement bend; the others
     * hand over to a segment that re-states the same row.
     */
    private boolean last;

    public Charge(@Nullable Value time, boolean fireOnRelease, boolean resets, boolean interruptable)
    {
        this.time = time;
        this.fireOnRelease = fireOnRelease;
        this.resets = resets;
        this.interruptable = interruptable;
    }

    // ======================== AUTHORING ========================
    /**
     * A hold, or with {@code Steps} a ladder of them.
     *
     * <pre>
     * { "Charge": 0.8 }
     * { "Charge": { }, "Hang": true }
     * { "Charge": { "Steps": { "Weak": 0.6, "Max": { "Time": 1.2, "Do": [ … ] } } },
     *   "Hang": true, "Release": "Cancel" }
     * { "Charge": 1.0, "MovementSpeed": 0.3 }
     * { "Charge": { "Steps": { … } }, "Hang": true,
     *   "Movement": { "Speed": 0.25, "Sprint": 0, "Jump": 0.4 } }
     * { "Charge": { "Steps": { … } }, "Hang": true, "Decay": 5 }
     * { "Charge": { "Steps": { … } }, "Hang": true, "Into": "Controlled" }
     * </pre>
     *
     * Entry keys are whole-hold policies. {@code Release} governs the first segment only; once a tier
     * is crossed a release always continues.
     */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        // Hang defaults on for a ladder, so the top tier waits for release.
        boolean stepped = config != null && Bson.has(config, "Steps");
        boolean hang = Bson.bool(entry, "Hang", stepped);
        // "Counts": false makes Steps thresholds within one press rather than rungs. Needed when a
        // crossing Stops the cast (e.g. opens a wheel): a banked but unspent tier would otherwise be
        // stepped over on the next press.
        boolean counts = stepped && Bson.bool(entry, "Counts", true);
        boolean fireOnRelease = !"Cancel".equalsIgnoreCase(Bson.str(entry, "Release", "Fire"));
        boolean interruptable = config == null || Bson.bool(config, "Interruptable", true);

        List<ChargeChain.Step> steps = new ArrayList<>();
        BsonDocument authored = config != null ? Bson.doc(config, "Steps") : null;
        if (authored != null)
        {
            for (Map.Entry<String, BsonValue> step : authored.entrySet())
            {
                if (Bson.isComment(step.getKey())) continue;
                steps.add(ChargeChain.Step.compile(step.getKey(), step.getValue(), out));
            }
        }
        else
        {
            // A bare charge is a one-segment chain.
            BsonValue time = Bson.primary(body, "Time");
            steps.add(ChargeChain.Step.of(time == null ? null : out.value(time, "Time", 0.0f),
                Bson.str(entry, "Tag", "")));
        }

        if (steps.isEmpty())
        {
            out.error("Steps", "a charge with a Steps block needs at least one step");
            return;
        }

        String[] names = new String[steps.size()];
        for (int i = 0; i < steps.size(); i++)
            names[i] = steps.get(i).name();

        BsonValue decay = Bson.get(entry, "Decay");
        // Same table Hold, Tell and Held.<Key> use.
        String into = Bson.str(entry, "Into", null);
        ChargeChain.emit(out, steps, fireOnRelease, hang, interruptable, counts,
            compileSpend(entry, out), ChargeShape.compile(entry, names), compileMovement(entry, out),
            decay == null || decay.isNull() ? null : out.value(decay, "Decay", 0.0f),
            into == null || into.isEmpty() ? 0 : AbilityRefs.KEYS.intern(into));
    }

    /**
     * The authored spend, or null to infer from position. {@code "Bank": true} and
     * {@code "Spend": false} are one claim; writing both is a load error. Needed for a chain spliced
     * into a caller, a whole-move chain that still spends, and a windup that spends a banked chant
     * (inference never applies to windups).
     */
    @Nullable
    private static Boolean compileSpend(BsonDocument entry, AbilityCompile out)
    {
        boolean hasBank = Bson.has(entry, "Bank");
        boolean hasSpend = Bson.has(entry, "Spend");

        if (hasBank && hasSpend)
        {
            out.error("Bank", "write either \"Bank\" or \"Spend\", not both — they are one claim");
            return null;
        }
        if (hasBank) return !Bson.bool(entry, "Bank", false);
        if (hasSpend) return Bson.bool(entry, "Spend", true);
        return null;
    }

    /**
     * The hold's movement bend from {@code MovementSpeed} (a scalar bend, multiplying Speed) or
     * {@code Movement}, or null.
     */
    @Nullable
    private static MovementProfile compileMovement(BsonDocument entry, AbilityCompile out)
    {
        boolean shorthand = Bson.has(entry, "MovementSpeed");
        if (!shorthand && !Bson.has(entry, "Movement")) return null;

        if (shorthand && Bson.has(entry, "Movement"))
        {
            out.error("MovementSpeed", "write either \"MovementSpeed\" or \"Movement\", not both");
            return null;
        }

        // Its own source, so a Movement verb's lift in the same ability does not end the charge's slow.
        return MovementProfile.compile(Bson.get(entry, shorthand ? "MovementSpeed" : "Movement"), out,
            MovementProfile.sourceFor(out.abilityId()) + ":Charge");
    }

    // ======================== CHAIN STAMPS (compile time) ========================
    public void setExit(int exit)
    {
        this.exit = exit;
    }

    public void setStep(int skip, int tier)
    {
        this.skip = skip;
        this.tier = tier;
    }

    public void setTiered(boolean tiered)
    {
        this.tiered = tiered;
    }

    public void setSpend(@Nullable Boolean spend)
    {
        this.spend = spend;
    }

    public void setDecay(@Nullable Value decay)
    {
        this.decay = decay;
    }

    public void setInto(int into)
    {
        this.into = into;
    }

    public void setShape(ChargeShape shape)
    {
        this.shape = shape;
    }

    public ChargeShape getShape() {
        return this.shape;
    }

    public void setMovement(@Nullable MovementProfile movement)
    {
        this.movement = movement;
    }

    public void setLast(boolean last)
    {
        this.last = last;
    }

    /** False only on the first segment of a chain authored {@code Release: "Cancel"}. */
    public boolean firesOnRelease() {
        return this.fireOnRelease;
    }

    @Override
    public boolean readsHold() {
        return true;
    }

    /**
     * Only an untimed segment wants a hold. A timed one answers false: crossing its clock is a branch
     * a tap can meaningfully fail (tap-toggle vs hold-wheel).
     */
    @Override
    public boolean wantsHold() {
        return this.time == null;
    }

    /**
     * Whether running this chain spends the build-up. Inferred at runtime (only the finished program
     * knows its length): an exit at the program's end is a banking chant.
     */
    private boolean spends(AbilityContext ctx)
    {
        if (this.spend != null) return this.spend;

        Program program = ctx.program();
        return program != null && this.exit < program.length();
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (this.resets) claim(ctx);
        // Recorded, not paid: AbilitySystems.finish settles it on END_COMPLETE, so a fizzled release
        // keeps the chant. Inference applies only to tiered chains (a windup must not consume someone
        // else's chant by position), but an explicit "Spend" on a windup is honoured.
        if ((this.tiered || this.spend != null) && !ctx.probing && spends(ctx))
            ctx.cast().spendCharge = true;

        // Already built: step over this tier and its crossing actions.
        if (this.tier > 0 && standing(ctx) >= this.tier)
        {
            // Hand back the hold credit the runner applied before this parking instruction, so it
            // lands on the segment actually held. See AbilityCast#holdCredit.
            ctx.cast().holdCredit = (int) Math.max(0L, ctx.tick() - ctx.duration().startTick);
            ctx.jump(this.skip);
            return;
        }

        AbilityCast.Duration schedule = ctx.duration();
        int ticks = this.time != null ? ctx.ticks(this.time.get(ctx)) : 0;
        // No clock: hold until release. Measured from the segment's own start, which differs from now
        // only when hold credit back-dated it. Floored at the next tick so a credit never resolves the
        // segment on the tick it parked, skipping the release read.
        schedule.endTick = ticks > 0 ? Math.max(schedule.startTick + ticks, ctx.tick() + 1) : Long.MAX_VALUE;
        schedule.interruptable = this.interruptable;
        bend(ctx);
        ctx.park();
    }

    /** Applies the bend and records it on the cast, so endings this class never sees can lift it. */
    private void bend(AbilityContext ctx)
    {
        if (this.movement == null || ctx.probing) return;

        this.movement.apply(ctx, ctx.getCasterRef());
        ctx.cast().movementSource = this.movement.source();
    }

    private void unbend(AbilityContext ctx)
    {
        if (this.movement == null || ctx.probing) return;

        this.movement.lift(ctx, ctx.getCasterRef());
        ctx.cast().movementSource = null;
    }

    /**
     * Fixes which entity the chain's crossings, decay and spend all write to: the {@code "Into"} held
     * entity, or the caster (null).
     */
    private void claim(AbilityContext ctx)
    {
        if (ctx.probing) return;

        // Also for windups: a previous chain's subject in the same cast must not receive a later spend.
        ctx.cast().chargeSubject = this.into == 0 ? null : held(ctx);
    }

    /** The entity {@code Into} names, or null. {@code AbilityRefs} validates on read, so a dead one is null. */
    @Nullable
    private Ref<EntityStore> held(AbilityContext ctx)
    {
        AbilityRefs refs = ctx.getComponent(ctx.getCasterRef(), AbilityRefs.getComponentType());
        return refs != null ? refs.get(this.into, ctx.tick()) : null;
    }

    /** The standing count, read through the same sentinel as {@code $Charge} so the two always agree. */
    private static float standing(AbilityContext ctx) {
        return ctx.read(ChargeGroups.CHARGE, ctx.cast().chargeSubject);
    }

    /**
     * Restarts the decay countdown. Called on every crossing and on release, so a hold never decays
     * under the player. Interrupts do not undo crossed tiers.
     */
    private void arm(AbilityContext ctx)
    {
        if (ctx.probing || standing(ctx) <= 0.0f) return;
        // A windup must not disarm somebody else's staircase.
        if (!this.tiered) return;

        float seconds = this.decay != null ? this.decay.get(ctx) : 0.0f;
        if (seconds < 0.0f) seconds = 0.0f;

        // Zero is written, not skipped, to disarm a staircase left by another ability. Both keys are
        // always written, and to the own group even when the count came from All.
        write(ctx, ChargeGroups.CHARGE_STEP, seconds);
        write(ctx, ChargeGroups.CHARGE_LEFT, seconds);
    }

    private static void write(AbilityContext ctx, @Nullable DataKey key, float value)
    {
        if (key == null) return;
        ctx.set(key, value, ctx.cast().chargeSubject);
    }

    @Override
    public void advance(AbilityContext ctx)
    {
        AbilityCast.Duration schedule = ctx.duration();
        long tick = ctx.tick();
        schedule.fraction = schedule.clockFraction(tick);

        if (!ctx.inputHeld())
        {
            // A cancel (another click, a swap, an abandoned interaction) aborts at any tier. The
            // bend is lifted by finish().
            if (ctx.cast().inputCancelled)
            {
                ctx.stop(AbilityContext.END_INTERRUPTED);
                return;
            }
            // Lift and re-arm before the jump: the instructions after the chain run this same tick.
            unbend(ctx);
            arm(ctx);
            if (this.fireOnRelease) ctx.jump(this.exit);
            else ctx.stop(AbilityContext.END_RELEASED);
            return;
        }

        if (schedule.endTick != Long.MAX_VALUE && tick >= schedule.endTick)
        {
            if (this.last) unbend(ctx);
            // Set, not add, so a seeded chain lands on its own tier. Tier 0 writes nothing.
            if (this.tier > 0) write(ctx, ChargeGroups.CHARGE, this.tier);
            arm(ctx);
            ctx.run();
        }
    }
}
