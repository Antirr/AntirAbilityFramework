package me.antir.abilityframework.builtin.ability.data.constructEntity;

import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir.ReservoirDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureDefinition;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.builtin.ability.data.values.Value;

import javax.annotation.Nullable;

/**
 * One compiled construct: an entity to spawn, with its own position and lifetime, whose behaviour is
 * compiled instructions. An immutable flyweight shared by every instance; per-instance state lives on
 * the entity's {@code ConstructEntity}.
 *
 * <ul>
 * <li>Params: a spawn resolves {@link #paramDefaults} (plus overrides) in the caster's context and stamps
 *     floats onto the entity; formulas inside the construct read them by slot.</li>
 * <li>Params are numbers only: names (effects, sounds) resolve at compile, so a construct that must
 *     behave two ways uses two states or two definitions.</li>
 * </ul>
 */
public final class ConstructEntityDefinition
{
    private final String id;
    /** Interned through {@code ConstructEntityRegistry.NAMES}; what a construct term matches on. */
    private final int index;

    private final String[] paramNames;
    private final Value[] paramDefaults;

    /** Resolved at spawn. Zero or less: until something ends it. */
    @Nullable
    private final Value lifetime;

    /** Seconds between pulses, resolved at spawn. Zero or less: no pulse. */
    @Nullable
    private final Value pulse;

    private final byte onOwnerEnd;

    private final AbilityStates states;

    /** A full program: it may park. */
    private final Program onSpawn;

    /** Every pulse, every state. A block: a repeating pulse must not park. */
    private final ActionList onPulse;

    private final ActionList[] statePulse;

    /** Independently-timed rows, each with its own interval and state scope; in addition to {@link #onPulse}. */
    private final ConstructPulse[] pulses;

    /**
     * Any row marked {@code SureHit}. Cached because it is asked every tick; it also makes the OnBuilt
     * pass run for files with no {@code OnBuilt} block, since marked rows wait for the build to finish.
     */
    private final boolean guaranteed;

    /**
     * Runs the first tick the {@link #structure} has finished writing (build completion has no term an
     * action list could poll). A block run on {@code Program.EMPTY}; never fires without a structure.
     */
    private final ActionList onBuilt;

    private final EndHandler[] onEnd;

    private final ConstructEntityBody body;

    /** Keys taken from the spawner and handed back on removal. */
    private final Carry.Spec carry;

    /** Null (not empty) keeps projectiles out of the sweep system's archetype. */
    @Nullable
    private final AreaDefinition area;

    @Nullable
    private final StructureDefinition structure;

    /** Null keeps the entity out of the reservoir watcher's archetype. */
    @Nullable
    private final ReservoirDefinition reservoir;

    public ConstructEntityDefinition(String id, int index, String[] paramNames, Value[] paramDefaults,
                        @Nullable Value lifetime, @Nullable Value pulse, byte onOwnerEnd,
                        AbilityStates states, Program onSpawn, ActionList onPulse,
                        ActionList[] statePulse, ConstructPulse[] pulses, ActionList onBuilt,
                        EndHandler[] onEnd, ConstructEntityBody body,
                        @Nullable AreaDefinition area, @Nullable StructureDefinition structure,
                        @Nullable ReservoirDefinition reservoir, Carry.Spec carry)
    {
        this.carry = carry != null ? carry : Carry.Spec.EMPTY;
        this.onBuilt = onBuilt != null ? onBuilt : ActionList.EMPTY;
        this.pulses = pulses != null ? pulses : ConstructPulse.EMPTY_ARRAY;
        this.guaranteed = anyGuaranteed(this.pulses);
        this.area = area;
        this.structure = structure;
        this.reservoir = reservoir;
        this.id = id;
        this.index = index;
        this.paramNames = paramNames;
        this.paramDefaults = paramDefaults;
        this.lifetime = lifetime;
        this.pulse = pulse;
        this.onOwnerEnd = onOwnerEnd;
        this.states = states;
        this.onSpawn = onSpawn;
        this.onPulse = onPulse;
        this.statePulse = statePulse;
        this.onEnd = onEnd;
        this.body = body;
    }

    public String id() {
        return this.id;
    }

    public int index() {
        return this.index;
    }

    public int paramCount() {
        return this.paramNames.length;
    }

    public String paramName(int slot) {
        return slot >= 0 && slot < this.paramNames.length ? this.paramNames[slot] : "";
    }

    public int paramSlot(@Nullable String name)
    {
        if (name == null) return -1;
        for (int i = 0; i < this.paramNames.length; i++)
        {
            if (this.paramNames[i].equals(name)) return i;
        }
        return -1;
    }

    @Nullable
    public Value paramDefault(int slot) {
        return slot >= 0 && slot < this.paramDefaults.length ? this.paramDefaults[slot] : null;
    }

    @Nullable
    public Value lifetime() {
        return this.lifetime;
    }

    @Nullable
    public Value pulse() {
        return this.pulse;
    }

    public byte onOwnerEnd() {
        return this.onOwnerEnd;
    }

    public AbilityStates states() {
        return this.states;
    }

    public Program onSpawn() {
        return this.onSpawn;
    }

    public ActionList onPulse() {
        return this.onPulse;
    }

    public ActionList statePulse(int state) {
        return state >= 0 && state < this.statePulse.length ? this.statePulse[state] : ActionList.EMPTY;
    }

    public ConstructPulse[] pulses() {
        return this.pulses;
    }

    public ActionList onBuilt() {
        return this.onBuilt;
    }

    public boolean guaranteed() {
        return this.guaranteed;
    }

    private static boolean anyGuaranteed(ConstructPulse[] rows)
    {
        for (ConstructPulse row : rows)
        {
            if (row.sureHit()) return true;
        }
        return false;
    }

    public EndHandler[] onEnd() {
        return this.onEnd;
    }

    public ConstructEntityBody body() {
        return this.body;
    }

    @Nullable
    public AreaDefinition area() {
        return this.area;
    }

    @Nullable
    public StructureDefinition structure() {
        return this.structure;
    }

    @Nullable
    public ReservoirDefinition reservoir() {
        return this.reservoir;
    }

    public Carry.Spec carry() {
        return this.carry;
    }

    @Override
    public String toString() {
        return "ConstructEntityDefinition{" + this.id + ", " + this.paramNames.length + " params}";
    }
}
