package me.antir.abilityframework.builtin.ability.api.events;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.CancellableEcsEvent;
import com.hypixel.hytale.protocol.MovementDirection;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.runtime.input.MovementArbiter;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * "This entity is trying to cast", dispatched on the caster before anything is checked or paid. Every
 * cast source (input, trigger, NPC, block, command) comes through here; a project adds a gate by
 * registering a system.
 *
 * <ul>
 * <li>Three stages, ordered by system group on {@code AbilityModule}: <b>Resolve</b> (fill in or rewrite
 *     the request), <b>Gate</b> (refuse via {@link #deny}), <b>Observe</b> (annotate; cannot change the
 *     outcome).</li>
 * <li>A HUD dispatches with {@link Purpose#PROBE} through the same gates. A probe must commit nothing
 *     (a contract, not enforced). An expensive gate opts out by also requiring
 *     {@code event.purpose() == Purpose.ACTIVATE} in {@code shouldProcessEvent}.</li>
 * <li>The program, level and context resolve lazily on first read and freeze the fields they came
 *     from; rewriting after the freeze throws.</li>
 * </ul>
 */
public final class CastRequest extends CancellableEcsEvent
{
    public enum Purpose
    {
        ACTIVATE,
        /** Answer whether it would run. Commits nothing. */
        PROBE
    }

    private static final int UNSET_LEVEL = -1;

    // ======================== IDENTITY ========================
    @Nonnull
    private final Store<EntityStore> store;
    @Nonnull
    private final ComponentAccessor<EntityStore> access;
    @Nonnull
    private final Ref<EntityStore> caster;
    @Nonnull
    private final Purpose purpose;
    /** Who raised it ({@code "Input"}, {@code "Trigger"}). Diagnostic only. */
    @Nonnull
    private final String source;

    // ======================== RESOLVE-STAGE STATE ========================
    @Nullable
    private AbilityKey ability;
    @Nullable
    private String bar;
    private int moveIndex;
    private int slot = -1;
    private int input;
    private int fallbackInput;
    private int button;
    private boolean inputHeld;
    private boolean tap;
    private boolean holdWanted;
    private int holdCredit;
    private MovementDirection direction = MovementDirection.None;
    private boolean moveResolved;
    private boolean requireBoundMove;

    /**
     * True on the re-raise a press settled on the {@link MovementArbiter} makes, so the press gate
     * does not park the same press a second time (it would never cast otherwise).
     */
    private boolean settled;

    private float[] takenAim;

    /**
     * Names its own ability rather than deferring to the loadout (an ability-bound weapon). Skips the
     * loadout resolve and the learned gate; costs and cooldowns still apply.
     */
    private boolean fixed;

    @Nullable
    private Ref<EntityStore> seededTarget;

    private int level = UNSET_LEVEL;

    @Nullable
    private Program program;
    private boolean programResolved;

    @Nullable
    private AbilityContext context;

    /** Set once {@link #program} has been read. */
    private boolean idFrozen;
    /** Set once {@link #context} has been built. */
    private boolean castFrozen;

    // ======================== VERDICT ========================
    @Nullable
    private String deniedBy;
    @Nullable
    private String blocked;
    private long remaining;
    private boolean unbound;
    private boolean pending;

    @Nullable
    private List<CastNote> notes;

    public CastRequest(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                       @Nonnull Ref<EntityStore> caster, @Nonnull String source, @Nonnull Purpose purpose)
    {
        this.store = store;
        this.access = access;
        this.caster = caster;
        this.source = source;
        this.purpose = purpose;
    }

    // ======================== IDENTITY ========================
    @Nonnull
    public Store<EntityStore> store() {
        return this.store;
    }

    /** The accessor every read should go through: a {@code CommandBuffer} inside a system, a {@code Store} outside. */
    @Nonnull
    public ComponentAccessor<EntityStore> access() {
        return this.access;
    }

    @Nonnull
    public Ref<EntityStore> caster() {
        return this.caster;
    }

    @Nonnull
    public Purpose purpose() {
        return this.purpose;
    }

    @Nonnull
    public String source() {
        return this.source;
    }

    public boolean isProbe() {
        return this.purpose == Purpose.PROBE;
    }

    // ======================== RESOLVE ========================
    /** Null while only a slot is known (an input press before {@code CastGateSystems.LoadoutResolve}). */
    @Nullable
    public AbilityKey ability() {
        return this.ability;
    }

    /** {@link #ability()} by name. */
    @Nullable
    public String abilityId() {
        return this.ability != null ? this.ability.name() : null;
    }

    /** {@link AbilityKey#NONE} counts as no ability, like null. */
    public CastRequest setAbility(@Nullable AbilityKey ability)
    {
        checkOpen(this.idFrozen, "abilityId");
        this.ability = ability == null || ability.isNone() ? null : ability;
        return this;
    }

    public CastRequest setAbilityId(@Nullable String abilityId) {
        return setAbility(AbilityKey.of(abilityId));
    }

    /** The bar a slot press should read, or null for whichever bar is focused. */
    @Nullable
    public String bar() {
        return this.bar;
    }

    public CastRequest setBar(@Nullable String bar)
    {
        checkOpen(this.idFrozen, "bar");
        this.bar = bar;
        return this;
    }

    public int moveIndex() {
        return this.moveIndex;
    }

    public CastRequest setMoveIndex(int moveIndex)
    {
        checkOpen(this.idFrozen, "moveIndex");
        this.moveIndex = moveIndex;
        this.moveResolved = true;
        return this;
    }

    /**
     * Whether something already chose the move, keeping the bind table off it. Needed because move 0 (the
     * top-level {@code Execute}) is a real answer.
     */
    public boolean isMoveResolved() {
        return this.moveResolved;
    }

    /**
     * The interned input the press meant (after gestures and modifiers), or {@code Inputs.NONE}. The slot
     * picks the ability, the input picks its move; unset takes the unbound move.
     */
    public int input() {
        return this.input;
    }

    public CastRequest setInput(int input)
    {
        checkOpen(this.idFrozen, "input");
        this.input = input;
        return this;
    }

    /**
     * The unmodified input of a chorded press, or {@code Inputs.NONE}. The resolve stage drops back to
     * it when the resolved ability binds no move to the chord ({@code MoveBinds.binds}), so a held
     * modifier over an ability that ignores it behaves exactly like the plain press.
     */
    public int fallbackInput() {
        return this.fallbackInput;
    }

    public CastRequest setFallbackInput(int fallbackInput)
    {
        checkOpen(this.idFrozen, "fallbackInput");
        this.fallbackInput = fallbackInput;
        return this;
    }

    /**
     * The physical button pressed (not the rewritten {@link #input()}), or {@link Inputs#NONE} for a
     * trigger, NPC or command. Stamped onto the cast ({@code AbilityCast.button}) so a hold belongs to its
     * button: a second ability button pressed mid-hold must not refresh or release the first one's hold.
     * {@code NONE} casts are matched on the slot alone.
     */
    public int button() {
        return this.button;
    }

    public CastRequest setButton(int button)
    {
        checkOpen(this.idFrozen, "button");
        this.button = button;
        return this;
    }

    /**
     * Whether the press needs a move actually bound to its input instead of falling through to the
     * top-level {@code Execute} of a moveless ability. Set by buttons with a fallback (a Pick that cycles
     * bars), which would otherwise never reach it.
     */
    public boolean requiresBoundMove() {
        return this.requireBoundMove;
    }

    public CastRequest setRequireBoundMove(boolean requireBoundMove)
    {
        checkOpen(this.idFrozen, "requireBoundMove");
        this.requireBoundMove = requireBoundMove;
        return this;
    }

    /** The input slot that raised this, or -1 for a triggered or scripted cast. */
    public int slot() {
        return this.slot;
    }

    public CastRequest setSlot(int slot)
    {
        checkOpen(this.castFrozen, "slot");
        this.slot = slot;
        return this;
    }

    public boolean inputHeld() {
        return this.inputHeld;
    }

    public CastRequest setInputHeld(boolean inputHeld)
    {
        checkOpen(this.castFrozen, "inputHeld");
        this.inputHeld = inputHeld;
        return this;
    }

    /**
     * Whether the press is still only a tap (down, but not yet long enough to count as a hold). The
     * resolve stage refuses it only if the move it reached wants a hold ({@link Program#wantsHold()});
     * this rides the request because the move is not known until the bind table is read.
     */
    public boolean isTap() {
        return this.tap;
    }

    public CastRequest setTap(boolean tap)
    {
        checkOpen(this.castFrozen, "tap");
        this.tap = tap;
        return this;
    }

    /**
     * Ticks the button was already down before this was raised ({@link AbilityCast#holdCredit}). Only
     * {@code HoldToCast} sets it, so the phase clock counts from the press rather than the commit.
     */
    public int holdCredit() {
        return this.holdCredit;
    }

    public CastRequest setHoldCredit(int ticks)
    {
        checkOpen(this.castFrozen, "holdCredit");
        this.holdCredit = Math.max(0, ticks);
        return this;
    }

    /**
     * Movement direction relative to facing at the press, from the input keys. A property of the press
     * because the engine only reports it in {@code InteractionSyncData}, never on a component.
     * {@code None} for unpressed casts and standing still.
     */
    public MovementDirection direction() {
        return this.direction;
    }

    public CastRequest setDirection(@Nullable MovementDirection direction)
    {
        checkOpen(this.castFrozen, "direction");
        this.direction = direction != null ? direction : MovementDirection.None;
        return this;
    }

    public boolean isFixed() {
        return this.fixed;
    }

    public CastRequest setFixed(boolean fixed)
    {
        checkOpen(this.idFrozen, "fixed");
        this.fixed = fixed;
        return this;
    }

    @Nullable
    public Ref<EntityStore> seededTarget() {
        return this.seededTarget;
    }

    public CastRequest setSeededTarget(@Nullable Ref<EntityStore> seededTarget)
    {
        checkOpen(this.castFrozen, "seededTarget");
        this.seededTarget = seededTarget;
        return this;
    }

    /** The caster's level unless overridden; {@link LearnedAbility#DEFAULT_LEVEL} if unlearned. */
    public int level()
    {
        if (this.level == UNSET_LEVEL)
        {
            AbilityStorageComponent storage = this.caster != null && this.caster.isValid()
                ? this.access.getComponent(this.caster, AbilityStorageComponent.getComponentType()) : null;
            this.level = storage != null && this.ability != null
                ? storage.getLevel(this.ability) : LearnedAbility.DEFAULT_LEVEL;
        }
        return this.level;
    }

    public CastRequest setLevel(int level)
    {
        checkOpen(this.castFrozen, "level");
        this.level = level;
        return this;
    }

    /** Resolved on first read, which freezes the ability id and move index. */
    @Nullable
    public Program program()
    {
        if (!this.programResolved)
        {
            this.programResolved = true;
            this.idFrozen = true;
            if (this.program == null && this.ability != null)
            {
                // Through the caster, not the table: a modded ability is a different compiled program.
                ProgramRegistry.Compiled compiled = AbilityPrograms.of(this.access, this.store, this.caster, this.ability);
                this.program = compiled != null ? compiled.move(this.moveIndex) : null;
            }
        }
        return this.program;
    }

    /** Swaps the program. Never mutate a {@link Program}: it is a flyweight shared by every caster. */
    public CastRequest setProgram(@Nullable Program program)
    {
        checkOpen(this.castFrozen, "program");
        this.program = program;
        this.programResolved = program != null;
        return this;
    }

    /**
     * The same execution the gates check and the cast runs. Built on first read, which freezes the
     * program and level; null when there is no program.
     */
    @Nullable
    public AbilityContext context()
    {
        if (this.context == null)
        {
            Program resolved = program();
            if (resolved == null) return null;

            this.castFrozen = true;
            this.context = AbilitySystems.buildContext(this, resolved);
            this.context.probing = isProbe();
        }
        return this.context;
    }

    public boolean hasContext() {
        return this.context != null;
    }

    // ======================== VERDICT ========================
    public boolean castable() {
        return !isCancelled();
    }

    /**
     * Refuses the cast. Both strings are diagnostic (nothing branches on them); a non-null {@code what}
     * also adds a blocking note. First refusal wins.
     *
     * @param by   the refusing gate: {@code "Cost"}, {@code "Cooldown"}
     * @param what what is missing: {@code "Cursed Energy"}
     */
    public void deny(String by, @Nullable String what)
    {
        if (isCancelled()) return;

        this.deniedBy = by;
        this.blocked = what;
        setCancelled(true);
        if (what != null) note(new CastNote(null, what, null, CastNote.BLOCKING));
    }

    /**
     * Refuses a press that addressed nothing (empty slot, or a button no move binds). The one verdict
     * callers may branch on, e.g. to take a key's fallback. Silent: adds no note.
     *
     * @param by {@code "Loadout"}, {@code "Move"}
     */
    public void denyUnbound(String by)
    {
        if (isCancelled()) return;
        this.unbound = true;
        deny(by, null);
    }

    /** False for every gate refusal, including a host system cancelling before anything resolved. */
    public boolean isUnbound() {
        return this.unbound;
    }

    /**
     * Holds a {@link #isTap() tap} back because its move only answers a hold. Refused before any gate
     * ("not yet", not "no"), and not unbound, so a key's fallback is not taken.
     */
    public void denyHoldWanted()
    {
        if (isCancelled()) return;
        this.holdWanted = true;
        deny("Hold", null);
    }

    public boolean holdWanted() {
        return this.holdWanted;
    }

    /**
     * Parks a press whose button is still ambiguous (sprint vs dodge) for an input policy. Unlike
     * {@link #denyHoldWanted}, which the interaction's own tick resumes, this is resumed by a sweep
     * because the edge-triggered chain has already ended. Silent, and not unbound.
     */
    public void denyPending()
    {
        if (isCancelled()) return;
        this.pending = true;
        deny("Pending", null);
    }

    public boolean isPending() {
        return this.pending;
    }

    public boolean isSettled() {
        return this.settled;
    }

    public CastRequest setSettled(boolean settled)
    {
        this.settled = settled;
        return this;
    }

    /**
     * The look {x, y, z} at press time, or null. Set by a waiting input policy, since the cast starts
     * ticks later; seeded into {@code Keys.AIM_*} ({@code $AimX}) when the context is built.
     */
    @Nullable
    public float[] takenAim() {
        return this.takenAim;
    }

    public CastRequest setTakenAim(@Nullable float[] aim)
    {
        this.takenAim = aim != null && aim.length >= 3 ? aim : null;
        return this;
    }

    @Nullable
    public String deniedBy() {
        return this.deniedBy;
    }

    @Nullable
    public String blocked() {
        return this.blocked;
    }

    /** Ticks until this would pass, when a gate could say; 0 when it passes or nothing knows. */
    public long remaining() {
        return this.remaining;
    }

    /** Reports a wait; the longest wins. */
    public void setRemaining(long ticks)
    {
        if (ticks > this.remaining) this.remaining = ticks;
    }

    // ======================== NOTES ========================
    /** Appends a line a readout may draw (the Observe stage's job). */
    public void note(CastNote note)
    {
        if (note == null) return;
        if (this.notes == null) this.notes = new ArrayList<>(2);
        this.notes.add(note);
    }

    /** Insertion order; sort by {@link CastNote#priority} to draw. */
    @Nonnull
    public List<CastNote> notes() {
        return this.notes != null ? this.notes : List.of();
    }

    // ======================== INTERNAL ========================
    private static void checkOpen(boolean frozen, String field)
    {
        if (frozen) throw new IllegalStateException("CastRequest." + field + " was changed after the cast"
            + " it decides had already been resolved; rewrite it from the Resolve stage instead");
    }

    @Override
    public String toString()
    {
        return "CastRequest{" + this.ability + " move " + this.moveIndex + ", slot " + this.slot
            + ", " + this.purpose + " from " + this.source
            + (isCancelled() ? ", denied by " + this.deniedBy + " (" + this.blocked + ")" : "") + "}";
    }
}
