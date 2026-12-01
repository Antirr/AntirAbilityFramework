package me.antir.abilityframework.builtin.ability3.component.book;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;

/**
 * Which STATE each ability is in, and which of its states have been unlocked — keyed by ability id.
 *
 * <p>This is the persisted counterpart of {@code AbilityUnlocks}, which holds the transient
 * requirement working set and is re-seeded from these flags on load.
 *
 * <p>Standalone: an entity carrying no state data reads every ability as sitting in its program's
 * default state with nothing unlocked, which is exactly the resting position. Note that state is a
 * property of the ABILITY as learned, not of the program — so the lookup key is the id, and the
 * program is only ever passed in to interpret it.
 */
public final class AbilityStates implements Component<EntityStore>
{
    /** Bit index beyond which a state cannot be tracked (the mask is one int). */
    private static final int MAX_STATES = 32;

    public static final BuilderCodec<AbilityStates> CODEC;

    private final IdRows rows = new IdRows();
    private String[] states = new String[0];
    /** Bit i = state i of this ability is UNLOCKED (one-shot; the unlock layer never clears it). */
    private int[] unlocked = new int[0];

    public static ComponentType<EntityStore, AbilityStates> getComponentType() {
        return AbilitiesModule.abilityStatesType();
    }

    // ======================== current state ========================

    /** The ability's current state name, or {@code defaultState} when it has never been set. */
    public String state(String abilityId, String defaultState)
    {
        int row = rows.rowOf(abilityId);
        if (row < 0 || row >= states.length) return defaultState;
        String state = states[row];
        return state == null || state.isEmpty() ? defaultState : state;
    }

    public void setState(String abilityId, String state)
    {
        int row = ensure(abilityId);
        states[row] = state != null ? state : "";
    }

    /**
     * The bit to match {@code Move.stateMask} against — "which of the ability's states is this in",
     * in the form the dispatch and UI walks compare. {@code 0} when the program scopes no moves to
     * states, which every move matches.
     */
    public int stateBit(String abilityId, AbilityProgram program)
    {
        return program == null ? 0 : program.stateBit(state(abilityId, program.defaultStateName));
    }

    // ======================== unlock flags ========================

    /** Whether state {@code stateIndex} has been unlocked (one-shot flag, never cleared). */
    public boolean isStateUnlocked(String abilityId, int stateIndex)
    {
        if (stateIndex < 0 || stateIndex >= MAX_STATES) return false;
        int row = rows.rowOf(abilityId);
        return row >= 0 && row < unlocked.length && (unlocked[row] & 1 << stateIndex) != 0;
    }

    /** Sets the one-shot unlocked flag — permanent; the unlock layer never clears it. */
    public void setStateUnlocked(String abilityId, int stateIndex)
    {
        if (stateIndex < 0 || stateIndex >= MAX_STATES) return;
        int row = ensure(abilityId);
        unlocked[row] |= 1 << stateIndex;
    }

    /** The raw per-state unlocked bitmask (bit i = state i unlocked); 0 when untracked. */
    public int stateUnlockedMask(String abilityId)
    {
        int row = rows.rowOf(abilityId);
        return row >= 0 && row < unlocked.length ? unlocked[row] : 0;
    }

    /** Whether a state may be used or entered now: it is ungated, or it has been unlocked. */
    public boolean isStateUsable(String abilityId, int stateIndex, AbilityProgram program)
    {
        if (program == null || (program.stateRequirementMask & 1 << stateIndex) == 0) return true;
        return isStateUnlocked(abilityId, stateIndex);
    }

    /**
     * Whether the ability's CURRENT state is usable — the check that used to be cached as the
     * {@code FLAG_STATE_LOCKED} bit on the book's {@code enabled[]} column.
     *
     * <p>Computed rather than stored: it is a pure function of (current state, unlock flags,
     * program), so a cached bit could only ever be stale or correct-by-luck. Every input is right
     * here, and the walk is a mask test.
     */
    public boolean isCurrentStateUsable(String abilityId, AbilityProgram program)
    {
        if (program == null) return true;
        return isStateUsable(abilityId, program.stateIndex(state(abilityId, program.defaultStateName)), program);
    }

    public boolean tracks(String abilityId) {
        return rows.rowOf(abilityId) >= 0;
    }

    /** Drops every record for the ability (unlearn). No-op when untracked. */
    public void forget(String abilityId)
    {
        int row = rows.removeRow(abilityId);
        if (row < 0) return;
        int size = rows.size();
        states = IdRows.removeAt(states, row, size + 1);
        unlocked = IdRows.removeAt(unlocked, row, size + 1);
    }

    public boolean isEmpty() {
        return rows.size() == 0;
    }

    private int ensure(String abilityId)
    {
        int row = rows.ensureRow(abilityId);
        if (rows.grew()) normalize();
        return row;
    }

    private void normalize()
    {
        int size = rows.size();
        states = IdRows.fit(states, size, "");
        unlocked = IdRows.fit(unlocked, size, 0);
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityStates copy = new AbilityStates();
        copy.rows.load(rows);
        copy.states = states.clone();
        copy.unlocked = unlocked.clone();
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(AbilityStates.class, AbilityStates::new)
            .append(new KeyedCodec<>("Ids", Codec.STRING_ARRAY), (c, v) -> c.rows.setIds(v), c -> c.rows.ids())
            .documentation("Ability ids this component records state for; the key column for States/Unlocked.").add()
            .append(new KeyedCodec<>("States", Codec.STRING_ARRAY), (c, v) -> c.states = v, c -> c.states)
            .documentation("Current state name per ability, parallel to Ids; empty or absent means the program's default.").add()
            .append(new KeyedCodec<>("Unlocked", Codec.INT_ARRAY), (c, v) -> c.unlocked = v, c -> c.unlocked)
            .documentation("Per-ability one-shot state-unlock flags (bit i = state i unlocked); written by the unlock layer.").add()
            .afterDecode(AbilityStates::normalize)
            .build();
    }
}
