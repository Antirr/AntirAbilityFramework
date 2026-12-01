package me.antir.abilityframework.builtin.ability.data.program;

import com.hypixel.hytale.protocol.MovementDirection;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.actions.resource.ICost;
import me.antir.abilityframework.builtin.ability.data.cast.CastLanes;
import me.antir.abilityframework.builtin.ability.data.cast.CastRules;

import me.antir.abilityframework.builtin.ability.data.keys.DeclaredKeys;
import me.antir.abilityframework.builtin.ability.data.values.Value;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Emits a {@link Program}. The compiler appends instructions in authored order and gets a pc back
 * for each; branches, loops and a charge ladder's early release are expressed by patching jump
 * targets afterwards. Knows nothing about what an instruction means.
 */
public final class ProgramBuilder
{
    private static final int[] NO_INTS = new int[0];

    private final List<IAction> code = new ArrayList<>();
    private final List<Value> castValues = new ArrayList<>();

    private final IntArrayList tagPc = new IntArrayList();
    private final IntArrayList tagId = new IntArrayList();

    private ActionList teardown = ActionList.EMPTY;

    private int defaultDirection = MovementDirection.None.getValue();
    private boolean exclusive;

    private int lane = CastLanes.MAIN;
    private CastRules rules = CastRules.NONE;

    /**
     * Set by {@link #build}. The move's builder stays selected while nested blocks compile, so a slot
     * claimed after build would index past a scratch already sized. Refusing the claim makes
     * {@code AbilityCompiler} demote the value to {@code Stage.TICK} instead.
     */
    private boolean sealed;

    // ======================== EMIT ========================
    /** Appends one instruction and returns its program counter. */
    public int emit(IAction action)
    {
        if (action == null) throw new IllegalArgumentException("cannot emit a null instruction");
        this.code.add(action);
        return this.code.size() - 1;
    }

    /** The pc the next {@link #emit} will return: the target for patching a forward jump. */
    public int next() {
        return this.code.size();
    }

    // ======================== NAMING ========================
    /** Names the instruction at a pc so a parked cast reports it by the authored spelling. */
    public void tag(int pc, String name)
    {
        int id = AbilityCast.Duration.tag(name);
        if (id == AbilityCast.Duration.NO_TAG) return;
        this.tagPc.add(pc);
        this.tagId.add(id);
    }

    // ======================== VALUES ========================
    /**
     * Claims the next cast-scratch slot for a {@code Stage.CAST} value, or -1 once sealed.
     */
    public int claimCastSlot()
    {
        if (this.sealed) return -1;
        this.castValues.add(null);
        return this.castValues.size() - 1;
    }

    public void setCastValue(int slot, Value value)
    {
        if (slot < 0 || slot >= this.castValues.size()) return;
        this.castValues.set(slot, value);
    }

    /** Not emitted as code: a teardown runs when no program counter will be reached again. */
    public void setTeardown(@Nullable ActionList teardown)
    {
        this.teardown = teardown != null ? teardown : ActionList.EMPTY;
    }

    public void setDefaultDirection(@Nullable MovementDirection direction)
    {
        this.defaultDirection = (direction != null ? direction : MovementDirection.None).getValue();
    }

    public void setExclusive(boolean exclusive) {
        this.exclusive = exclusive;
    }

    /** Ignores an unknown lane: the compiler has already reported it with the file and move named. */
    public void setLane(int lane)
    {
        if (CastLanes.exists(lane)) this.lane = lane;
    }

    public void setRules(@Nullable CastRules rules) {
        this.rules = rules != null ? rules : CastRules.NONE;
    }

    // ======================== BUILD ========================
    /**
     * Freezes everything emitted into a program. Declared keys are collected from the finished
     * instructions, so one rewritten or dropped by a desugar leaves no stale slot.
     */
    public Program build(String id, int abilityId, IntSet tags, List<ICost> requirements) {
        return build(id, abilityId, tags, requirements, null);
    }

    /**
     * As above, plus keys declared outside the instructions, e.g. a marker's {@code "Data"} block read
     * as {@code $Amp}: a read declares nothing, so the slot would otherwise not exist.
     */
    public Program build(String id, int abilityId, IntSet tags, List<ICost> requirements, @Nullable int[] extraKeys)
    {
        this.sealed = true;
        IAction[] instructions = this.code.toArray(IAction.EMPTY_ARRAY);

        IntSet declared = new IntOpenHashSet();
        for (IAction action : instructions)
            action.declare(declared::add);
        if (extraKeys != null)
        {
            for (int keyId : extraKeys)
                declared.add(keyId);
        }

        Value[] values = this.castValues.isEmpty()
            ? Value.EMPTY_ARRAY
            : this.castValues.toArray(Value.EMPTY_ARRAY);

        int[] pcs = this.tagPc.isEmpty() ? NO_INTS : this.tagPc.toIntArray();
        int[] ids = this.tagId.isEmpty() ? NO_INTS : this.tagId.toIntArray();
        sortByPc(pcs, ids);

        // The teardown writes into the same cast's slots.
        this.teardown.declare(declared::add);

        // Authored costs only; tag cooldowns are gated by CastGateSystems.CooldownGate.
        ICost[] required = requirements == null || requirements.isEmpty()
            ? ICost.EMPTY_ARRAY
            : requirements.toArray(ICost.EMPTY_ARRAY);

        return new Program(id, abilityId, instructions, values,
            DeclaredKeys.of(declared.toIntArray()), pcs, ids, required, tags,
            this.teardown, this.defaultDirection, this.exclusive, this.lane, this.rules);
    }

    /** Insertion-sorts the (few) tag pairs by pc for {@link Program#tagAt}. */
    private static void sortByPc(int[] pcs, int[] ids)
    {
        for (int i = 1; i < pcs.length; i++)
        {
            int pc = pcs[i];
            int id = ids[i];
            int j = i - 1;
            while (j >= 0 && pcs[j] > pc)
            {
                pcs[j + 1] = pcs[j];
                ids[j + 1] = ids[j];
                j--;
            }
            pcs[j + 1] = pc;
            ids[j + 1] = id;
        }
    }
}
