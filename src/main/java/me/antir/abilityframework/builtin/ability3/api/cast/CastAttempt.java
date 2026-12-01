package me.antir.abilityframework.builtin.ability3.api.cast;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.data.FailReason;

import javax.annotation.Nullable;

/**
 * One cast ATTEMPT, handed to every {@link CastHandler} in a phase — one MUTABLE object the way
 * {@code Damage} is, rather than a fresh immutable record per handler.
 *
 * <p><b>Not an event.</b> It is never dispatched: {@link CastDispatch} calls handlers directly and
 * the caller reads the verdict out of the returned object on the same line, because a press needs
 * its answer synchronously. The bus events are the neighbours in {@code api.events} —
 * {@code AbilityCastRequestEvent} to veto a cast before it runs, {@code AbilityCastEvent} to be
 * told what happened after. An ATTEMPT is also all this is: PRECHECK runs before any
 * {@code core.cast.Cast} exists, and on the read-only probe path none is ever created.
 *
 * <p>Reused across the walk and not retained: copy anything you need to keep.
 */
public final class CastAttempt
{
    private Store<EntityStore> store;
    private CommandBuffer<EntityStore> commandBuffer;
    private Ref<EntityStore> caster;
    private AbilityContext context;
    private AbilityProgram program;
    private AbilityProgram.Move move;
    private CastPhase phase = CastPhase.PRECHECK;
    private CastResult result = CastResult.OK;
    private FailReason reason = FailReason.NONE;
    private String detail;

    /** Framework-internal: (re)binds this attempt for one phase walk. */
    public CastAttempt bind(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                          @Nullable AbilityContext context, AbilityProgram program, @Nullable AbilityProgram.Move move,
                          CastPhase phase)
    {
        this.store = store;
        this.commandBuffer = commandBuffer;
        this.caster = caster;
        this.context = context;
        this.program = program;
        this.move = move;
        this.phase = phase;
        this.result = CastResult.OK;
        this.reason = FailReason.NONE;
        this.detail = null;
        return this;
    }

    /**
     * THE handle for touching entities: read a component, ensure one, put one, invoke an event,
     * reach a resource. It is the tick's COMMAND BUFFER behind the interface, which is the only
     * correct answer on the cast path — a component attached earlier this tick is invisible to the
     * store until the buffer is consumed, so a store-side read would miss what the very press that
     * led here just attached.
     *
     * <p>Handed out as {@link ComponentAccessor} rather than as a store/buffer PAIR the handler has
     * to choose between, because there is no choice to make: one of the two is always wrong, and
     * the seam should not ask an author to know which. Same call as
     * {@code BlockingProvider.query} and the {@code GuardModifier} seam take.
     *
     * <p>One trap the interface does not protect you from: {@code ensureAndGetComponent} is blind to
     * the buffer's own pending queue, so two writers attaching the same component in one tick
     * double-add and kill the world thread. To attach-or-fetch, go through the context
     * ({@code context().ensureComponent}) — it routes via {@code PendingComponents} — or read with
     * {@code getComponent} and let something that owns the component create it.
     */
    public ComponentAccessor<EntityStore> accessor() {
        return commandBuffer;
    }

    /**
     * The raw store — the escape hatch for the few APIs that are typed to it and cannot be widened
     * (a HUD push, a serialization helper). Read components through {@link #accessor()} instead: the
     * store cannot see this tick's pending changes, and {@code Store.invoke} inside a tick kills the
     * world thread.
     */
    public Store<EntityStore> store() {
        return store;
    }

    public Ref<EntityStore> caster() {
        return caster;
    }

    /** The live cast context, or null in a phase that has none yet (a read-only precheck). */
    @Nullable
    public AbilityContext context() {
        return context;
    }

    public AbilityProgram program() {
        return program;
    }

    /**
     * Substitutes the PROGRAM this cast runs — the seam's answer to "which compiled definition is
     * this press actually casting". Every later handler in the walk sees it, and the funnel reads it
     * back when the walk ends, so a substitution reaches the timeline rather than only the handlers
     * downstream of it.
     *
     * <p>This is how the framework's own modifier-variant resolution is expressed
     * ({@code ModifierVariantHandler}, PRECHECK at the lowest order): the funnel hands in the BASE
     * program and the handler swaps in the caster's talent variant. A host mod ordering itself after
     * it can swap again — a domain rewriting a technique, an item forcing a fixed build.
     *
     * <p>Only ever a substitution of the SAME ability: id, move layout and unlock indices are
     * assumed to line up, because the funnel has already resolved a move index against the incoming
     * program. Handing back an unrelated program will not throw, it will simply cast the wrong
     * move — the same contract {@code AbilityDefinitions.variantFor} has always had.
     *
     * <p>PRECHECK only. The ACTIVATE walk runs after the gate has been paid and the timeline is
     * being built, and END after it is over; a swap there is silently too late, so both ignore it.
     */
    public void useProgram(@Nullable AbilityProgram program)
    {
        if (program == null || phase != CastPhase.PRECHECK) return;
        this.program = program;
    }

    /** The move being cast, or null when the funnel has not selected one. */
    @Nullable
    public AbilityProgram.Move move() {
        return move;
    }

    public CastPhase phase() {
        return phase;
    }

    public CastResult result() {
        return result;
    }

    public FailReason reason() {
        return reason;
    }

    @Nullable
    public String detail() {
        return detail;
    }

    public boolean isFailed() {
        return result != CastResult.OK;
    }

    /**
     * Vetoes the cast. The FIRST failure wins and the rest of the phase is skipped, so a handler
     * cannot quietly overwrite another's reason with its own.
     */
    public void fail(CastResult result, FailReason reason, @Nullable String detail)
    {
        if (this.result != CastResult.OK) return;
        this.result = result != null ? result : CastResult.FAILED;
        this.reason = reason != null ? reason : FailReason.UNSPECIFIED;
        this.detail = detail;
    }

    public void fail(CastResult result, FailReason reason) {
        fail(result, reason, null);
    }
}
