package me.antir.abilityframework.builtin.ability3.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;

import java.util.Arrays;

/**
 * Per-entity materialized slot state (moves-runners-dispatch design 6.2): what this
 * entity's input slots DO right now beyond the static program defaults. Lazily attached
 * — an entity that never chains a combo or swaps a move slot carries nothing.
 *
 * <p>Holds the two dynamic layers:
 * <ul>
 * <li><b>Combo next-hints</b> (design 6.3): {@code (program, nextRef, expiry,
 * expectedRef)} per slot ordinal, written by a stage's cast, read by the next press.
 * Two field writes per swing; a program identity mismatch (ability switched, hot
 * reload) silently invalidates — correct semantics for free.</li>
 * <li><b>Move overrides</b> (the MoveBar heritage): per bind-index overrides scoped to
 * ONE ability, self-invalidating when a different ability dispatches. SetMoveSlot's
 * Grab-swaps-Primary-to-Launch writes here.</li>
 * </ul>
 *
 * Deliberately non-persistent (combat-scoped; relog clears). {@code generation} bumps
 * on every write — the future client-sync dirty flag (design 8).
 */
public class ResolvedSlots implements Component<EntityStore>
{
    private static final AbilityProgram[] NO_PROGRAMS = new AbilityProgram[0];
    private static final int[] NO_INTS = new int[0];
    private static final long[] NO_LONGS = new long[0];

    // ---- combo hints, indexed by slot ordinal ----
    private AbilityProgram[] hintProgram = NO_PROGRAMS;
    /** Encoded moveRef of the hinted next stage (AbilityProgram.encodeMoveRef). */
    private int[] hintNextRef = NO_INTS;
    /** Encoded moveRef the slot's base must still resolve to for the hint to apply. */
    private int[] hintExpectedRef = NO_INTS;
    private long[] hintExpiry = NO_LONGS;

    // ---- move overrides (one ability's worth, MoveBar semantics) ----
    private AbilityProgram overrideProgram;
    /** Per bind index (program.moveBinds order): move index + 1, 0 = no override. */
    private int[] overrides = NO_INTS;

    /**
     * Mirrored state-variant bits (Variants), maintained edge-triggered by the watcher
     * purely so {@link #generation} bumps when a slot's MEANING changes (sync, design 8).
     * Resolution reads the live engine state, never this mirror.
     */
    private int variantBits;
    private int generation;
    /** Last generation the sync seam pushed; transient bookkeeping for SlotSyncSystem. */
    private transient int syncedGeneration = -1;

    public static ComponentType<EntityStore, ResolvedSlots> getComponentType() {
        return AbilitiesModule.resolvedSlotsType();
    }

    public int generation() {
        return generation;
    }

    public int variantBits() {
        return variantBits;
    }

    /** Edge-triggered variant mirror write; bumps the sync generation on change only. */
    public void setVariantBits(int bits)
    {
        if (bits == variantBits) return;
        variantBits = bits;
        generation++;
    }

    /** @return true when the sync seam should push (and marks this generation pushed). */
    public boolean claimSync()
    {
        if (syncedGeneration == generation) return false;
        syncedGeneration = generation;
        return true;
    }

    // ==================== combo hints ====================
    /** Writes a next-hint on a slot ordinal: 2 field writes + expiry (design 6.3). */
    public void writeHint(int ordinal, AbilityProgram program, int expectedRef, int nextRef, long expiryTick)
    {
        if (ordinal < 0) return;
        ensureHintCapacity(ordinal + 1);
        hintProgram[ordinal] = program;
        hintExpectedRef[ordinal] = expectedRef;
        hintNextRef[ordinal] = nextRef;
        hintExpiry[ordinal] = expiryTick;
        generation++;
    }

    /**
     * The hinted next move when the hint is live and the slot's base still matches, else
     * null. Non-consuming: a gate-failed press retries the same stage within the window
     * (legacy ComboState behavior); a successful stage's payload REWRITES the hint. Stale
     * hints clear lazily.
     */
    public AbilityProgram.Move takeHint(int ordinal, AbilityProgram baseProgram, int baseRef, long tick)
    {
        if (ordinal < 0 || ordinal >= hintProgram.length || hintProgram[ordinal] == null) return null;
        AbilityProgram program = hintProgram[ordinal];
        boolean live = program == baseProgram && tick <= hintExpiry[ordinal] && hintExpectedRef[ordinal] == baseRef;
        if (!live)
        {
            hintProgram[ordinal] = null;
            generation++;
            return null;
        }
        return program.moveRef(hintNextRef[ordinal]);
    }

    private void ensureHintCapacity(int size)
    {
        if (hintProgram.length >= size) return;
        hintProgram = Arrays.copyOf(hintProgram, size);
        hintNextRef = Arrays.copyOf(hintNextRef, size);
        hintExpectedRef = Arrays.copyOf(hintExpectedRef, size);
        hintExpiry = Arrays.copyOf(hintExpiry, size);
    }

    // ==================== move overrides ====================
    /** Drops the overrides when they belong to a different ability than {@code program}. */
    private void syncOverrides(AbilityProgram program)
    {
        if (overrideProgram != null && overrideProgram.id.equals(program.id))
        {
            if (overrideProgram != program)
            {
                // Same ability, recompiled (hot reload / variant swap): indexes still
                // line up by bind order, adopt the new flyweight.
                overrideProgram = program;
                if (overrides.length != program.moveBinds.length)
                    overrides = program.moveBinds.length > 0 ? new int[program.moveBinds.length] : NO_INTS;
            }
            return;
        }
        overrideProgram = program;
        overrides = program.moveBinds.length > 0 ? new int[program.moveBinds.length] : NO_INTS;
        generation++;
    }

    /** The override move index for a bind slot, or -1 when none (use the program defaults). */
    public int override(AbilityProgram program, int bindIndex)
    {
        if (bindIndex < 0 || overrideProgram == null || !overrideProgram.id.equals(program.id) || bindIndex >= overrides.length)
            return -1;
        int stored = overrides[bindIndex];
        return stored > 0 && stored - 1 < program.moves.length ? stored - 1 : -1;
    }

    public void setOverride(AbilityProgram program, int bindIndex, int moveIndex)
    {
        syncOverrides(program);
        if (bindIndex >= 0 && bindIndex < overrides.length)
        {
            overrides[bindIndex] = moveIndex + 1;
            generation++;
        }
    }

    public void clearOverride(AbilityProgram program, int bindIndex)
    {
        if (overrideProgram == null || !overrideProgram.id.equals(program.id)) return;
        if (bindIndex >= 0 && bindIndex < overrides.length)
        {
            overrides[bindIndex] = 0;
            generation++;
        }
    }

    /** Clears every override (the "back to attack + block" reset). */
    public void clearAllOverrides()
    {
        Arrays.fill(overrides, 0);
        generation++;
    }

    // The held-charge scratch that used to live here is gone. A hold is the cast's first SEGMENT
    // now, so the clock, the crossed-tier count and the "is a hold live on this ordinal?" question
    // are all read off the live Cast — see AbilityActivator.chargingCast. Keeping a second copy of
    // that state beside the cast is precisely what let a slot re-resolve mid-hold and hand the
    // release a different move than the one being charged.

    @Override
    public Component<EntityStore> clone()
    {
        ResolvedSlots copy = new ResolvedSlots();
        copy.hintProgram = hintProgram.length > 0 ? hintProgram.clone() : NO_PROGRAMS;
        copy.hintNextRef = hintNextRef.length > 0 ? hintNextRef.clone() : NO_INTS;
        copy.hintExpectedRef = hintExpectedRef.length > 0 ? hintExpectedRef.clone() : NO_INTS;
        copy.hintExpiry = hintExpiry.length > 0 ? hintExpiry.clone() : NO_LONGS;
        copy.overrideProgram = overrideProgram;
        copy.overrides = overrides.length > 0 ? overrides.clone() : NO_INTS;
        copy.variantBits = variantBits;
        copy.generation = generation;
        return copy;
    }
}
