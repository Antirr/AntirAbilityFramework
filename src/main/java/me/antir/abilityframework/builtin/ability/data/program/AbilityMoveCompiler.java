package me.antir.abilityframework.builtin.ability.data.program;

import me.antir.abilityframework.builtin.ability.data.cast.CastLanes;
import me.antir.abilityframework.builtin.ability.data.cast.CastRules;
import me.antir.abilityframework.builtin.ability.data.cast.Gestures;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.cast.Modifiers;
import me.antir.abilityframework.builtin.ability.data.cast.MoveStates;
import me.antir.abilityframework.builtin.ability.data.leveling.Leveling;
import me.antir.abilityframework.builtin.ability.data.leveling.LevelingCompiler;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityAsset;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.asset.Names;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockCompiler;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockGate;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockGates;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles an ability document into a {@link ProgramRegistry.Compiled}; one instance per asset, used
 * once. {@link AbilityCompiler} compiles instruction lists; this class knows the file: header, moves,
 * bind table, gates, states and levelling.
 *
 * <p>Phases run strictly in this order so each move compiles in one pass:
 * <ol>
 *   <li>Header: {@code ChargeGroup}, {@code Params}, {@code Tags}, {@code Resources}, {@code Finally},
 *       {@code Tasks}, {@code Exclusive}, {@code Lane}, {@code Rules}, state names, file
 *       {@code Unlock}.</li>
 *   <li>Moves: {@code Execute} as move 0, then {@code Moves} in declaration order. The compiler calls
 *       back through {@link AbilityCompiler.MoveHost} for binds and up-front costs.</li>
 *   <li>Tail: state bodies, {@code Leveling}, gate mask, bind table.</li>
 * </ol>
 *
 * <p>The move index is persisted: it is the move half of a {@code FieldPath}, the bit in
 * {@link UnlockGates} and the player's saved {@code unlockedMoves}, and a per-move resource key.
 * Renumbering it moves what players have unlocked; {@code Bson.merge} keeps existing key positions so a
 * {@code Parent} or mod {@code Patch} cannot reorder moves.
 */
public final class AbilityMoveCompiler implements AbilityCompiler.MoveHost
{
    private final AbilityCompiler compiler;
    private final List<String> errors;
    private final int maxLevel;

    private final MoveBinds.Builder binds = new MoveBinds.Builder();

    /** Every declared gesture, kept until the file is read so supersede conflicts can be reported. */
    private final List<GestureBind> gestureBinds = new ArrayList<>();

    /** @param base the authored {@code Interaction} the taps are counted on */
    private record GestureBind(String moveName, String base, int taps) {}

    /** Moves whose declared {@code Resources} pay something at activation; read by {@link #reportGestures}. */
    private final Set<String> paysUpFront = new HashSet<>();

    private final List<String> stateNames = new ArrayList<>();

    private AbilityMoveCompiler(AbilityCompiler compiler, int maxLevel, List<String> errors)
    {
        this.compiler = compiler;
        this.maxLevel = maxLevel;
        this.errors = errors;
    }

    // ======================== THE DOCUMENT PASS ========================
    /** @return the compiled set, or null when the asset declares nothing runnable */
    @Nullable
    public static ProgramRegistry.Compiled compile(AbilityAsset asset, List<String> errors)
    {
        // "@Name" substitution first, so every reader below sees the resolved words.
        BsonDocument body = Names.resolve(asset.getBody(), errors);
        AbilityCompiler compiler = AbilityCompiler.forAsset(asset.getId(), asset.getMaxLevel(), errors);
        AbilityMoveCompiler moves = new AbilityMoveCompiler(compiler, asset.getMaxLevel(), errors);
        return moves.compileDocument(asset, body);
    }

    @Nullable
    private ProgramRegistry.Compiled compileDocument(AbilityAsset asset, BsonDocument body)
    {
        AbilityCompiler compiler = this.compiler;

        // Before any move: a Charge resolves its keys through this. No group means the ability's own id.
        ChargeGroups.declare(compiler.ownerIndex(), Bson.str(body, "ChargeGroup", null), asset.getId());
        compiler.params(Bson.doc(body, "Params"));

        // Tags are per file, shared by every move, and expanded to their dotted ancestry. The old
        // {"Key": ["Value"]} map would read as untagged silently, so it is reported here.
        if (Bson.isLegacyTagMap(body, "Tags"))
            this.errors.add("Tags: a flat list of dotted paths now — [\"arcane.type.technique\"], not {\"Type\": [\"Technique\"]}");

        // File-level Resources are paid at the head of every move; file-level Finally runs when any
        // move ends. Exclusive, Lane and Rules are file defaults a move may override.
        compiler.openAbility(
            Bson.doc(body, "Resources"),
            Bson.get(body, "Finally"),
            CooldownKeys.tagsExpanded(Bson.tagPaths(body, "Tags")).indexes(),
            // Named option lists a Selector draws from; reachable by mods.
            Bson.doc(body, "Tasks"),
            Bson.bool(body, "Exclusive", false),
            compiler.readLane(body, CastLanes.MAIN),
            CastRules.compile(Bson.get(body, "Rules"), CastRules.NONE, compiler));

        BsonDocument states = Bson.doc(body, "States");
        this.stateNames.addAll(AbilityStates.readNames(states, compiler));

        List<Program> programs = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<UnlockGate> moveGates = new ArrayList<>();

        UnlockGate abilityGate = UnlockCompiler.compile(Bson.get(body, "Unlock"), compiler, "Unlock");

        // Execute is move 0 with no gate of its own (it is the ability). An authored empty
        // "Execute": [] still declares it (a passive that runs nothing); Bson.merge leaves the key
        // absent for a spliced "+Execute": [] so it cannot renumber the moves.
        BsonValue execute = Bson.get(body, "Execute");
        if (execute != null && !execute.isNull())
        {
            names.add("");
            programs.add(compiler.compileMove("Execute", 0, "", null, Bson.asList(execute), this));
            moveGates.add(UnlockGate.OPEN);
        }

        BsonDocument moves = Bson.doc(body, "Moves");
        if (moves != null)
        {
            for (Map.Entry<String, BsonValue> move : moves.entrySet())
            {
                if (Bson.isComment(move.getKey())) continue;

                // A move is its instruction list, or an object with a "Do" beside its own keys.
                BsonDocument config = Bson.asDoc(move.getValue());
                boolean configured = config != null && Bson.has(config, "Do");
                List<BsonValue> entries = configured
                    ? Bson.list(config, "Do")
                    : Bson.asList(move.getValue());

                if (!configured && config != null
                    && (Bson.has(config, "Resources") || Bson.has(config, "Unlock") || Bson.has(config, "Finally")))
                {
                    this.errors.add("Moves/" + move.getKey()
                        + ": a move declaring Resources, Unlock or Finally holds its instructions under \"Do\"");
                }

                int index = programs.size();
                names.add(move.getKey());
                programs.add(compiler.compileMove("Moves/" + move.getKey(), index,
                    move.getKey(), configured ? config : null, entries, this));

                UnlockGate moveGate = configured
                    ? UnlockCompiler.compile(Bson.get(config, "Unlock"), compiler,
                        "Moves/" + move.getKey() + "/Unlock")
                    : UnlockGate.OPEN;

                // No mask bit to record the unlock in: drop the gate rather than kill the move.
                if (!moveGate.isOpen() && index >= UnlockGates.MAX_MOVES)
                {
                    this.errors.add("Moves/" + move.getKey() + ": only the first "
                        + UnlockGates.MAX_MOVES + " moves may declare an Unlock; this one is #"
                        + index + " and its gate is dropped");
                    moveGate = UnlockGate.OPEN;
                }
                moveGates.add(moveGate);
            }
        }

        AbilityStates compiledStates = compileStates(states);
        Leveling leveling = compileLeveling(Bson.get(body, "Leveling"));

        if (programs.isEmpty())
        {
            this.errors.add("declares neither an Execute nor any Moves");
            return null;
        }
        reportGestures();

        UnlockGates gates = UnlockGates.of(abilityGate, moveGates);
        return new ProgramRegistry.Compiled(compiler.ownerKey(),
            programs.toArray(new Program[0]), names.toArray(new String[0]),
            this.binds.build(this::bindWarning, gates.gatedMask()), compiledStates, gates, leveling);
    }

    private void bindWarning(String moveName, String message) {
        this.errors.add("Moves/" + moveName + ": " + message);
    }

    // ======================== BINDS ========================
    /**
     * Reads which button a move answers, and under what conditions. Called from inside the move's
     * compile so {@code When} values carry the move's field path.
     *
     * <pre>
     * "Grid":  { "Interaction": "Secondary", "When": "Level &gt;= 2", "State": "Lapse", "Do": [ ... ] }
     * "Arm":   { "Interaction": "Use", "Taps": 2 }
     * "Land":  { "Interaction": "Airborne", "Edge": "Exit" }
     * "Rush":  { "Interaction": "Use", "Taps": 2, "Modifier": "Alt" }
     * </pre>
     *
     * <ul>
     * <li>{@code "Interaction"}: a button or movement state. Absent means unbound (not an error).</li>
     * <li>{@code "When"}: predicate or array (AND). {@code "State"}: name or array. {@code "Priority"}:
     *     tiebreak. See {@link MoveBinds} for ordering.</li>
     * <li>{@code "Taps"}, {@code "Edge"}, {@code "TapSeconds"}, {@code "RepeatSeconds"}: make a gesture.
     *     Ids are derived from the spec by {@link Gestures}, so equal shapes share an id.</li>
     * <li>{@code "Modifier"}: a held chord key, applied over the gesture id by {@link Modifiers}. A
     *     chorded press falls back to the plain bind when the ability declares no chord.</li>
     * </ul>
     *
     * @return the interned base button (for aim slots), or {@link Inputs#NONE} when unbound
     */
    @Override
    public int readBind(@Nullable BsonDocument config, String name, int index)
    {
        if (config == null) return Inputs.NONE;

        String base = Bson.str(config, "Interaction", "");
        int edge = Gestures.edge(Bson.str(config, "Edge", ""));
        int taps = Bson.i(config, "Taps", 1);
        int input = Gestures.intern(base, edge, taps,
            Bson.f(config, "TapSeconds", 0.0f), Bson.f(config, "RepeatSeconds", 0.0f));
        input = Modifiers.intern(input, Bson.str(config, "Modifier", ""));

        if (input == Inputs.NONE)
        {
            if (Bson.has(config, "When") || Bson.has(config, "Priority"))
                this.compiler.error("Interaction", "a move with a When or a Priority has no Interaction to bind them to");
            if (Bson.has(config, "Taps") || Bson.has(config, "Edge"))
                this.compiler.error("Interaction", "a move with a Taps or an Edge has no Interaction to count them on");
            if (Bson.has(config, "Modifier"))
                this.compiler.error("Interaction", "a move with a Modifier has no Interaction to modify; a modifier"
                    + " re-points a BUTTON and is not a button of its own");
            return Inputs.NONE;
        }

        checkGesture(config, base, edge, taps, name);
        // The base spelling, not the derived id: policies and press stamps belong to the physical key.
        // Interned before the When compiles so input id order stays stable.
        int bound = Inputs.intern(base);

        List<BsonValue> conditions = Bson.list(config, "When");
        Predicate[] guards = conditions.isEmpty() ? null : new Predicate[conditions.size()];
        String[] authored = conditions.isEmpty() ? new String[0] : new String[conditions.size()];

        // Detached: the press is decided before a cast (and its scratch) exists.
        this.compiler.beginDetached();
        try
        {
            for (int i = 0; i < conditions.size(); i++)
            {
                BsonValue condition = conditions.get(i);
                guards[i] = this.compiler.predicate(condition, "When");
                String text = Bson.asString(condition);
                authored[i] = text != null ? text.trim() : "";
            }
        }
        finally
        {
            this.compiler.endDetached();
        }

        this.binds.add(name, index, input, stateMask(Bson.get(config, "State"), name), guards, authored,
            Bson.i(config, "Priority", 0));
        return bound;
    }

    private void checkGesture(BsonDocument config, String base, int edge, int taps, String moveName)
    {
        if (taps < 1) this.compiler.error("Taps", "must be at least 1");
        if (taps > 1 && edge != Gestures.TAP && Bson.has(config, "Edge"))
        {
            // intern() already forced TAP; report the ignored key.
            this.compiler.error("Edge", "is ignored when Taps is more than 1: counting presses IS the tap edge");
        }
        if (MoveStates.indexOf(base) == 0 && edge == Gestures.EXIT)
        {
            this.compiler.error("Edge", "\"Exit\" needs a movement state to leave; '" + base + "' is a button."
                + " A button's release is the end of its press, not an edge of its own");
        }

        this.gestureBinds.add(new GestureBind(moveName, base, Math.max(1, taps)));
    }

    /**
     * Called by the compiler when a move's declared {@code Resources} pay an amount at activation
     * (decided from the compiled costs; a declared cooldown arms at cast end and does not count).
     */
    @Override
    public void paysUpFront(String moveName)
    {
        if (moveName != null && !moveName.isEmpty()) this.paysUpFront.add(moveName);
    }

    /**
     * Warns when a multi-tap move supersedes a fewer-tap move on the same base that pays up front.
     * The single press fires instantly and the extra tap interrupts it, so an activation-time cost is
     * spent on a cast that is torn down. Costs written inside the action list are unaffected.
     */
    private void reportGestures()
    {
        for (GestureBind longer : this.gestureBinds)
        {
            if (longer.taps() <= 1) continue;

            for (GestureBind shorter : this.gestureBinds)
            {
                if (shorter == longer || shorter.taps() >= longer.taps()) continue;
                if (!shorter.base().equals(longer.base())) continue;
                if (!this.paysUpFront.contains(shorter.moveName())) continue;

                this.errors.add("Moves/" + longer.moveName() + ": supersedes '" + shorter.moveName()
                    + "' on " + longer.base() + " (" + longer.taps() + " taps beats " + shorter.taps()
                    + "), but '" + shorter.moveName() + "' declares Resources outside its action list"
                    + " and so pays them at activation — every " + longer.taps() + "-tap will spend"
                    + " them on a cast it then interrupts. Move the cost into the action list, where"
                    + " it is paid where it stands");
            }
        }
    }

    /** The states a move answers in, as a mask; absent means every state. Unknown names are load errors. */
    private long stateMask(@Nullable BsonValue authored, String moveName)
    {
        if (authored == null || authored.isNull()) return MoveBinds.EVERY_STATE;

        long mask = 0L;
        for (BsonValue entry : Bson.asList(authored))
        {
            String name = Bson.asString(entry);
            int index = name == null ? -1 : this.stateNames.indexOf(name);
            if (index < 0)
            {
                this.compiler.error("State", "'" + name + "' is not a state this ability declares");
                continue;
            }
            mask |= AbilityStates.bit(index);
        }
        // Every name was wrong: fall back to unscoped rather than silently disabling the move.
        return mask == 0L ? MoveBinds.EVERY_STATE : mask;
    }

    // ======================== STATES ========================
    /** Detached: a transition runs inside somebody else's cast and has no scratch of its own. */
    private AbilityStates compileStates(@Nullable BsonDocument authored)
    {
        this.compiler.beginDetached();
        try
        {
            return AbilityStates.compile(authored, this.stateNames, this.compiler);
        }
        finally
        {
            this.compiler.endDetached();
        }
    }

    /** Detached: curves evaluate at load and tap amounts on damage events, never inside a cast. */
    private Leveling compileLeveling(@Nullable BsonValue authored)
    {
        this.compiler.beginDetached();
        try
        {
            return LevelingCompiler.compile(authored, this.compiler, this.maxLevel, "Leveling");
        }
        finally
        {
            this.compiler.endDetached();
        }
    }
}
