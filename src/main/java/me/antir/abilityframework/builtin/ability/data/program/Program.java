package me.antir.abilityframework.builtin.ability.data.program;

import com.hypixel.hytale.protocol.MovementDirection;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.Chooser;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Parking;
import me.antir.abilityframework.builtin.ability.data.actions.resource.CooldownCost;
import me.antir.abilityframework.builtin.ability.data.actions.resource.Costs;
import me.antir.abilityframework.builtin.ability.data.actions.resource.ICost;
import me.antir.abilityframework.builtin.ability.data.cast.CastLanes;
import me.antir.abilityframework.builtin.ability.data.cast.CastRules;
import me.antir.abilityframework.builtin.ability.data.keys.DeclaredKeys;
import me.antir.abilityframework.builtin.ability.data.values.Value;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * One compiled ability move: a flat instruction array run by a program counter.
 *
 * <ul>
 * <li>Immutable flyweight shared by every entity casting it; per-entity state lives on
 *     {@code AbilityCast}.</li>
 * <li>Loops and branches lower to jumps, so a parking action may sit anywhere. Resuming is
 *     {@code code[pc]}; what follows a phase is {@code pc + 1}.</li>
 * </ul>
 */
public final class Program
{
    private static final int[] NO_TAGS = new int[0];

    public static final Program EMPTY = new Program("", -1, IAction.EMPTY_ARRAY,
        Value.EMPTY_ARRAY, DeclaredKeys.NONE, NO_TAGS, NO_TAGS, ICost.EMPTY_ARRAY, IntSets.EMPTY_SET,
        ActionList.EMPTY, MovementDirection.None.getValue(), false, CastLanes.MAIN, CastRules.NONE);

    private final String id;
    /** Interned {@code FieldPath.ABILITIES} index: what a modifier matches against. */
    private final int abilityId;

    private final IAction[] code;

    /** The {@code Stage.CAST} values in scratch-slot order, filled once per tick by {@code CastScratch}. */
    private final Value[] castValues;

    private final DeclaredKeys declaredKeys;

    /** Sparse {@code pc -> tag} table, ascending by pc (binary-searched). Read only when parking. */
    private final int[] tagPc;
    private final int[] tagId;

    /**
     * Every cost this program is certain to reach, checked at the gate and paid where authored.
     *
     * <ul>
     * <li>Costs the cast may skip (a branch arm, a selector option, a meter's completion) are left
     *     out: hoisting them would demand affording every alternative at once.</li>
     * <li>These are the same cost objects the instructions hold, so "could I cast this" and the cast
     *     cannot disagree.</li>
     * </ul>
     */
    private final ICost[] requirements;

    /** The ability's interned tags, shared by every move: what a tag cooldown matches against. */
    private final IntSet tags;

    /**
     * Runs when the cast ends however it ended (completion, release, cancel, unpaid upkeep,
     * interrupt). Held here rather than in the code because a program counter cannot reach
     * "wherever we were"; the runner calls it from the one place a cast ends.
     */
    private final ActionList teardown;

    /** Derived in the constructor so it holds for every way a program is built. */
    private final boolean wantsHold;

    private final boolean chooserOnly;

    /**
     * What a directionless press of this move is read as ({@code MovementDirection} value;
     * {@code None} when unauthored). Stamped on the cast so every {@code Dir.} read agrees. Per move,
     * not per ability: a grounded dodge wants the standing backstep, an air dash wants forward.
     */
    private final int defaultDirection;

    /**
     * A fall-through ({@code Fallback}) press may not displace this move while it is parked; it is
     * refused before it costs anything. Deliberate presses still displace normally. Off by default.
     */
    private final boolean exclusive;

    /** Which parked-cast slot this move takes ({@link CastLanes}); {@link CastLanes#MAIN} by default. */
    private final int lane;

    /** Which abilities may end this move, and which may not start while it runs. */
    private final CastRules rules;

    /**
     * Every cooldown row this program declares, as parallel key/declaration arrays. Built at compile
     * so pool size and lockout can be read at rest, at the caster's current level. At most about two
     * entries (ability row and move row), so a linear match.
     */
    private final int[] cooldownKeys;
    private final CooldownCost[] cooldowns;

    Program(String id, int abilityId, IAction[] code, Value[] castValues,
            DeclaredKeys declaredKeys, int[] tagPc, int[] tagId, ICost[] requirements, IntSet tags,
            ActionList teardown, int defaultDirection, boolean exclusive, int lane, CastRules rules)
    {
        this.defaultDirection = defaultDirection;
        this.exclusive = exclusive;
        this.lane = lane;
        this.rules = rules != null ? rules : CastRules.NONE;
        this.id = id;
        this.abilityId = abilityId;
        this.code = code;
        this.castValues = castValues;
        this.declaredKeys = declaredKeys;
        this.tagPc = tagPc;
        this.tagId = tagId;
        this.requirements = requirements != null ? requirements : ICost.EMPTY_ARRAY;
        this.tags = tags != null ? tags : IntSets.EMPTY_SET;
        this.teardown = teardown != null ? teardown : ActionList.EMPTY;
        this.wantsHold = wantsHold(code);
        this.chooserOnly = chooserOnly(code);

        CooldownIndex index = new CooldownIndex();
        // Requirements first: a hoisted block is the same cost object the code holds, so the key
        // dedupe collapses the two.
        index.take(this.requirements);
        if (code != null)
        {
            for (IAction action : code)
            {
                if (action instanceof Costs block) index.take(block);
            }
        }
        this.cooldownKeys = index.keys();
        this.cooldowns = index.costs();
    }

    /**
     * Whether every instruction is a {@link Chooser} (a wheel, selector or radial and nothing else).
     * The transient loadout cursor ({@code Compiled#bindsAnyOtherMove}) does not count such a move as a
     * real binding.
     */
    public boolean chooserOnly() {
        return this.chooserOnly;
    }

    private static boolean chooserOnly(IAction[] code)
    {
        // Empty is not menu-only; true here would lose the ability its cursor.
        if (code == null || code.length == 0) return false;
        for (IAction action : code)
        {
            if (!(action instanceof Chooser)) return false;
        }
        return true;
    }

    /**
     * Whether a tap of this program is meaningless: its first parking phase reads the hold (a charge
     * or channel) and only release resolves it. Lets a slot key treat a short press as "select only".
     *
     * <ul>
     * <li>The scan skips ordinary instructions (a channel behind an animation is still a channel).</li>
     * <li>It stops at the first phase on its own clock (windup, delay): the tap already bought
     *     something. A {@code Delay} in front of a hold therefore hides the hold; put it after.</li>
     * </ul>
     */
    public boolean wantsHold() {
        return this.wantsHold;
    }

    private static boolean wantsHold(IAction[] code)
    {
        if (code == null) return false;
        for (IAction action : code)
        {
            if (!(action instanceof Parking phase)) continue;
            if (!phase.readsHold()) return false;
            if (phase.wantsHold()) return true;
        }
        return false;
    }

    public ActionList teardown() {
        return this.teardown;
    }

    public int defaultDirection() {
        return this.defaultDirection;
    }

    public boolean exclusive() {
        return this.exclusive;
    }

    public int lane() {
        return this.lane;
    }

    public CastRules rules() {
        return this.rules;
    }

    // ======================== DECLARED COOLDOWNS ========================
    /**
     * The cooldown declared against one row, or null. The declaration holds expressions, so unlike
     * the entity's armed row it answers at the caster's current level, grade and modifiers.
     */
    @Nullable
    public CooldownCost cooldown(int keyId)
    {
        for (int i = 0; i < this.cooldownKeys.length; i++)
        {
            if (this.cooldownKeys[i] == keyId) return this.cooldowns[i];
        }
        return null;
    }

    /** Collects cooldown declarations, one per row key; the first writer wins. */
    private static final class CooldownIndex
    {
        private int[] keys = new int[2];
        private CooldownCost[] costs = new CooldownCost[2];
        private int count;

        void take(@Nullable ICost[] block)
        {
            if (block == null) return;
            for (ICost cost : block) add(cost);
        }

        void take(Costs block)
        {
            for (int i = 0; i < block.size(); i++) add(block.at(i));
        }

        private void add(@Nullable ICost cost)
        {
            if (!(cost instanceof CooldownCost cooldown)) return;

            for (int i = 0; i < this.count; i++)
            {
                if (this.keys[i] == cooldown.keyId()) return;
            }
            if (this.count == this.keys.length)
            {
                this.keys = Arrays.copyOf(this.keys, this.count * 2);
                this.costs = Arrays.copyOf(this.costs, this.count * 2);
            }
            this.keys[this.count] = cooldown.keyId();
            this.costs[this.count++] = cooldown;
        }

        int[] keys() {
            return Arrays.copyOf(this.keys, this.count);
        }

        CooldownCost[] costs() {
            return Arrays.copyOf(this.costs, this.count);
        }
    }

    public ICost[] requirements() {
        return this.requirements;
    }

    public IntSet tags() {
        return this.tags;
    }

    public String id() {
        return this.id;
    }

    public int abilityId() {
        return this.abilityId;
    }

    /** The owning ability's key, or {@link AbilityKey#NONE} for {@link #EMPTY}. */
    public AbilityKey key()
    {
        AbilityKey key = AbilityKey.byIndex(this.abilityId);
        return key != null ? key : AbilityKey.NONE;
    }

    public int length() {
        return this.code.length;
    }

    public boolean isEmpty() {
        return this.code.length == 0;
    }

    /** Hot read: no bounds check. */
    public IAction at(int pc) {
        return this.code[pc];
    }

    @Nullable
    public IAction atOrNull(int pc) {
        return pc >= 0 && pc < this.code.length ? this.code[pc] : null;
    }

    public Value[] castValues() {
        return this.castValues;
    }

    public int castValueCount() {
        return this.castValues.length;
    }

    public DeclaredKeys declaredKeys() {
        return this.declaredKeys;
    }

    /** The interned name of the instruction at a pc, or {@link AbilityCast.Duration#NO_TAG}. Called only when parking. */
    public int tagAt(int pc)
    {
        int found = Arrays.binarySearch(this.tagPc, pc);
        return found >= 0 ? this.tagId[found] : AbilityCast.Duration.NO_TAG;
    }

    @Override
    public String toString() {
        return "Program{" + this.id + ", " + this.code.length + " instructions, "
            + this.castValues.length + " cast values, tags=" + Arrays.toString(this.tagId) + "}";
    }
}
