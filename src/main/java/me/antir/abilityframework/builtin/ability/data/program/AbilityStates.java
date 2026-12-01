package me.antir.abilityframework.builtin.ability.data.program;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.state.SetState;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * An ability's (or construct's) stances: the names it may be in, and what entering or leaving one
 * does. A state is an index and a move's scope is a bit in a {@code long}, so dispatch is one
 * {@code AND}. At most {@link #MAX} states, checked at compile.
 *
 * <p>Authored keys per state under {@code "States"}:
 * <ul>
 * <li>{@code "Display"}, {@code "Icon"}, {@code "Description"}: listing only, never read by dispatch.</li>
 * <li>{@code "Hidden"}: kept out of wheels and cycling.</li>
 * <li>{@code "Default"}: the starting state (indexes still follow declaration order).</li>
 * <li>{@code "OnEnter"}/{@code "OnExit"}: blocks run inline in whatever changed the stance. Not
 *     programs, so they cannot park and contend with the live cast.</li>
 * <li>{@code "While"}: ANDed predicates the stance keeps needing. {@code "Else"}: where it falls when
 *     they fail (default state when omitted). Checked by {@link #settle}, not tracked.</li>
 * </ul>
 */
public final class AbilityStates
{
    /** An ability with no {@code States} block: the state is always 0. */
    public static final AbilityStates NONE = new AbilityStates(new String[] { "" }, new String[] { "" },
        new String[] { "" }, new String[] { "" }, 0L,
        new ActionList[] { ActionList.EMPTY }, new ActionList[] { ActionList.EMPTY }, 0,
        new Predicate[][] { null }, new int[] { AbilityStates.UNKNOWN }, 0L);

    /** One state per bit of a move's scope mask. */
    public static final int MAX = 64;

    public static final int UNKNOWN = -1;

    private final String[] names;
    private final String[] displays;
    private final String[] icons;
    private final String[] descriptions;
    private final long hidden;
    private final ActionList[] onEnter;
    private final ActionList[] onExit;

    private final int defaultIndex;

    /**
     * Each state's {@code While} (ANDed), or null. Compiled detached: a guard is asked with no cast
     * in hand, so nothing inside may resolve through cast scratch.
     */
    private final Predicate[][] guards;

    private final int[] fallbacks;

    /** Bit per guarded state, so an unguarded stance is ruled out by one {@code AND}. */
    private final long guarded;

    public AbilityStates(String[] names, String[] displays, String[] icons, String[] descriptions,
                         long hidden, ActionList[] onEnter, ActionList[] onExit, int defaultIndex,
                         Predicate[][] guards, int[] fallbacks, long guarded)
    {
        this.names = names;
        this.displays = displays;
        this.icons = icons;
        this.descriptions = descriptions;
        this.hidden = hidden;
        this.onEnter = onEnter;
        this.onExit = onExit;
        this.defaultIndex = defaultIndex;
        this.guards = guards;
        this.fallbacks = fallbacks;
        this.guarded = guarded;
    }

    public int defaultIndex() {
        return this.defaultIndex;
    }

    public boolean isDeclared() {
        return this.names.length > 1 || !this.names[0].isEmpty();
    }

    public int count() {
        return this.names.length;
    }

    /** The index for a state name, or {@link #UNKNOWN}. Linear scan; never per tick. */
    public int indexOf(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return UNKNOWN;
        for (int i = 0; i < this.names.length; i++)
        {
            if (this.names[i].equals(name)) return i;
        }
        return UNKNOWN;
    }

    /** The name of a state, or {@code ""}. The form that persists. */
    public String name(int index) {
        return index >= 0 && index < this.names.length ? this.names[index] : "";
    }

    /** The authored {@code Display}, or the state's name. */
    public String display(int index)
    {
        if (index < 0 || index >= this.displays.length) return "";
        String display = this.displays[index];
        return display.isEmpty() ? name(index) : display;
    }

    public boolean hasDisplay(int index) {
        return index >= 0 && index < this.displays.length && !this.displays[index].isEmpty();
    }

    public String icon(int index) {
        return index >= 0 && index < this.icons.length ? this.icons[index] : "";
    }

    public String description(int index) {
        return index >= 0 && index < this.descriptions.length ? this.descriptions[index] : "";
    }

    public static long bit(int index) {
        return index >= 0 && index < MAX ? 1L << index : 1L;
    }

    public boolean isHidden(int index) {
        return index >= 0 && index < MAX && (this.hidden & (1L << index)) != 0;
    }

    public ActionList onEnter(int index) {
        return index >= 0 && index < this.onEnter.length ? this.onEnter[index] : ActionList.EMPTY;
    }

    public ActionList onExit(int index) {
        return index >= 0 && index < this.onExit.length ? this.onExit[index] : ActionList.EMPTY;
    }

    // ======================== GUARDS ========================
    public boolean anyGuarded() {
        return this.guarded != 0L;
    }

    public boolean isGuarded(int index) {
        return index >= 0 && index < MAX && (this.guarded & (1L << index)) != 0;
    }

    /** Where a state falls when its guard stops holding, or {@link #UNKNOWN}. */
    public int fallback(int index) {
        return index >= 0 && index < this.fallbacks.length ? this.fallbacks[index] : UNKNOWN;
    }

    /** Whether a state's {@code While} still holds; true when it declares none. */
    public boolean holds(AbilityContext ctx, int index)
    {
        if (index < 0 || index >= this.guards.length) return true;

        Predicate[] guard = this.guards[index];
        if (guard == null) return true;

        for (Predicate condition : guard)
        {
            if (!condition.test(ctx)) return false;
        }
        return true;
    }

    /** The state after stepping {@code direction} from {@code from}, skipping hidden ones and wrapping. */
    public int step(int from, int direction)
    {
        int count = this.names.length;
        if (count <= 1) return from;

        int step = direction < 0 ? -1 : 1;
        for (int i = 1; i <= count; i++)
        {
            int at = Math.floorMod(from + step * i, count);
            if (at == from) break;
            if (!isHidden(at)) return at;
        }
        return from;
    }

    // ======================== COMPILING ========================
    /**
     * Reads only the state names. Split from {@link #compile} because moves need the names before
     * they compile, and the {@code OnEnter}/{@code OnExit} blocks compile after.
     */
    public static List<String> readNames(@Nullable BsonDocument authored, AbilityCompile out)
    {
        List<String> names = new ArrayList<>();
        if (authored == null) return names;

        for (String key : authored.keySet())
        {
            if (Bson.isComment(key)) continue;
            if (names.contains(key))
            {
                out.error("States", "'" + key + "' is declared twice");
                continue;
            }
            if (names.size() >= MAX)
            {
                out.error("States", "at most " + MAX + " states may be declared; '" + key
                    + "' and everything after it is dropped");
                return names;
            }
            names.add(key);
        }
        return names;
    }

    public static AbilityStates compile(@Nullable BsonDocument authored, List<String> stateNames,
                                        AbilityCompile out)
    {
        if (stateNames.isEmpty()) return NONE;

        int count = stateNames.size();
        String[] names = stateNames.toArray(new String[0]);
        String[] displays = new String[count];
        String[] icons = new String[count];
        String[] descriptions = new String[count];
        ActionList[] onEnter = new ActionList[count];
        ActionList[] onExit = new ActionList[count];
        Predicate[][] guards = new Predicate[count][];
        int[] fallbacks = new int[count];
        String[] elseNames = new String[count];
        long hidden = 0L;
        long guarded = 0L;
        int defaultIndex = 0;

        out.push("States");
        try
        {
            for (int i = 0; i < count; i++)
            {
                BsonDocument config = Bson.doc(authored, names[i]);

                String display = Bson.str(config, "Display", "");
                displays[i] = display != null ? display : "";
                String icon = Bson.str(config, "Icon", "");
                icons[i] = icon != null ? icon : "";
                String description = Bson.str(config, "Description", "");
                descriptions[i] = description != null ? description : "";
                if (Bson.bool(config, "Hidden", false)) hidden |= bit(i);
                if (Bson.bool(config, "Default", false)) defaultIndex = i;

                elseNames[i] = Bson.str(config, "Else", "");
                fallbacks[i] = UNKNOWN;

                out.push(names[i]);
                try
                {
                    onEnter[i] = out.block(Bson.get(config, "OnEnter"), "OnEnter", AbilityCompile.Reach.CONDITIONAL);
                    onExit[i] = out.block(Bson.get(config, "OnExit"), "OnExit", AbilityCompile.Reach.CONDITIONAL);

                    List<BsonValue> conditions = Bson.list(config, "While");
                    if (!conditions.isEmpty())
                    {
                        Predicate[] guard = new Predicate[conditions.size()];
                        for (int c = 0; c < guard.length; c++)
                            guard[c] = out.predicate(conditions.get(c), "While");

                        guards[i] = guard;
                        guarded |= bit(i);
                    }
                }
                finally
                {
                    out.pop();
                }
            }
        }
        finally
        {
            out.pop();
        }

        if ((hidden & bit(defaultIndex)) != 0)
        {
            out.error("States", "'" + names[defaultIndex] + "' is the default state and is also Hidden;"
                + " an owner would start in a state no wheel can leave");
        }

        // After the loop: an Else may name a later state, and the default is only known now.
        for (int i = 0; i < count; i++)
        {
            String named = elseNames[i] != null ? elseNames[i] : "";
            if (named.isEmpty())
            {
                fallbacks[i] = defaultIndex;
            }
            else
            {
                int to = stateNames.indexOf(named);
                if (to == UNKNOWN)
                    out.error("States", "'" + names[i] + "' falls back to '" + named
                        + "', which this ability does not declare");
                fallbacks[i] = to;
            }

            if ((guarded & bit(i)) == 0) continue;

            if (fallbacks[i] == i)
            {
                out.error("States", "'" + names[i] + "' guards itself with While and falls back to"
                    + " itself; a guard that cannot be left is a state nothing can ever get out of");
                guarded &= ~bit(i);
                guards[i] = null;
            }
        }
        return new AbilityStates(names, displays, icons, descriptions, hidden, onEnter, onExit, defaultIndex,
            guards, fallbacks, guarded);
    }

    // ======================== LOOKUP ========================
    /**
     * The stance an entity's ability is in: the one lookup dispatcher, verb and term share. An entity
     * without a row for the ability (e.g. an ability-bound item's wielder) reads as the default.
     */
    public static int of(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                         @Nullable AbilityKey ability, AbilityStates states)
    {
        if (!states.isDeclared()) return 0;

        if (owner == null || !owner.isValid()) return states.defaultIndex();
        AbilityStorageComponent storage = access.getComponent(owner, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        return row != null ? row.stateIndex(states) : states.defaultIndex();
    }

    public static int of(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                         @Nullable String abilityId, AbilityStates states)
    {
        return of(access, owner, AbilityKey.find(abilityId), states);
    }

    public static int of(AbilityContext ctx)
    {
        Program program = ctx.program();
        if (program == null) return 0;

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(ctx.getStore(), ctx.getCasterRef(),
            program.key(), ctx.tick(), ctx.tps());
        if (compiled == null) return 0;
        return of(ctx.getStore(), ctx.getCasterRef(), program.key(), compiled.states());
    }

    // ======================== SETTLING ========================
    /**
     * Drops an owner out of any stance whose {@code While} stopped holding and returns the state they
     * end in.
     *
     * <ul>
     * <li>Run from both a coarse sweep (prompt exit hooks) and the press path (a press must not resolve
     *     against a stale stance).</li>
     * <li>Follows the fallback chain, bounded by the state count so a ring settles.</li>
     * </ul>
     */
    public static int settle(CommandBuffer<EntityStore> commands, @Nullable Ref<EntityStore> owner,
                             AbilityKey ability, ProgramRegistry.Compiled compiled, long tick, int tps)
    {
        AbilityStates states = compiled.states();
        if (owner == null || !owner.isValid() || !states.isDeclared()) return 0;
        if (!states.anyGuarded()) return of(commands, owner, ability, states);

        AbilityStorageComponent storage = commands.getComponent(owner, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        // No row: nowhere to record a stance, so always the default.
        if (row == null) return states.defaultIndex();

        int state = row.stateIndex(states);
        AbilityContext ctx = null;

        for (int hop = 0; hop < states.names.length; hop++)
        {
            if (!states.isGuarded(state)) return state;

            if (ctx == null)
            {
                // Built lazily on the ability's Execute so ctx.program() is non-null (as SetState.arm does).
                Program program = compiled.execute();
                ctx = AbilitySystems.contextOn(commands, owner, program != null ? program : Program.EMPTY,
                    row.level(), tick, tps);
            }

            if (states.holds(ctx, state)) return state;

            int to = states.fallback(state);
            if (to == UNKNOWN || to == state) return state;

            // The ordinary verb, so OnExit/OnEnter run as for an authored stance change.
            ctx.flow = AbilityContext.RUN;
            SetState.to(ability, states.name(to)).execute(ctx);

            int now = row.stateIndex(states);
            // The write did not take (or a transition reverted it): stop rather than spin.
            if (now == state) return state;
            state = now;
        }
        return state;
    }

    @Override
    public String toString() {
        return "AbilityStates" + java.util.Arrays.toString(this.names);
    }
}
