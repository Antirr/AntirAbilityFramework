package me.antir.abilityframework.builtin.ability.data.program;

import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.MovementDirection;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.actions.StructuralTags;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Parking;
import me.antir.abilityframework.builtin.ability.data.actions.resource.Costs;
import me.antir.abilityframework.builtin.ability.data.actions.resource.ICost;
import me.antir.abilityframework.builtin.ability.data.cast.CastLanes;
import me.antir.abilityframework.builtin.ability.data.cast.CastRules;
import me.antir.abilityframework.builtin.ability.data.cast.Gestures;
import me.antir.abilityframework.builtin.ability.data.cast.Modifiers;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.leveling.Progression;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityAsset;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.asset.BundleAsset;
import me.antir.abilityframework.builtin.ability.data.asset.Names;
import me.antir.abilityframework.builtin.ability.data.keys.Keys;
import me.antir.abilityframework.builtin.ability.data.cast.InputPolicy;
import me.antir.abilityframework.builtin.ability.data.registry.InputPolicyRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockGates;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocking;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocks;
import me.antir.abilityframework.builtin.ability.data.values.FieldPath;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.TagBits;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.data.values.terms.FunctionTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.ParamTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.ProductTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.ValueTerm;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityModAsset;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityMod;
import me.antir.abilityframework.builtin.ability.data.registry.ModRegistry;
import me.antir.abilityframework.builtin.ability.builtin.witness.Witnessing;
import me.antir.abilityframework.builtin.ability.data.registry.VariantRegistry;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles authored instruction lists into a {@link Program}, once at load.
 *
 * <p>Knows only entry lists, values, bundle splices, param scopes and diagnostics, so constructs,
 * markers and input policies compile through it too. What an ability file is (header, moves, binds,
 * gates, states, levelling) belongs to {@link AbilityMoveCompiler}, which drives one of these per
 * asset through {@link #openAbility}, {@link #compileMove} and {@link MoveHost}.
 *
 * <ul>
 * <li>An instruction is {@code { "<Verb>": … }} plus reserved sibling keys; the verb is looked up by
 *     spelling in the registry.</li>
 * <li>Nothing throws: every problem is a diagnostic against the authored path and drops only the
 *     owning ability.</li>
 * </ul>
 */
public final class AbilityCompiler implements AbilityVocabulary.AbilityCompile
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /**
     * Entry-level keys that modify the verb beside them ({@code Then}/{@code Else} beside {@code If},
     * the charge policies) rather than being verbs.
     *
     * <ul>
     * <li>Any key an action reads off its own entry ({@code Bson.x(entry, "Foo")}) must be listed, or
     *     {@link #verbOf} counts it as a second verb and the whole asset fails to compile.</li>
     * <li>A word may be here AND be a verb ({@code Movement}, {@code Fail}): it only loses to another
     *     verb in the same entry; {@link #reservedVerbOf} still finds it when alone.</li>
     * </ul>
     */
    private static final java.util.Set<String> RESERVED = java.util.Set.of(
        "Then", "Else", "Do", "Fail", "Tag", "Name", "Comment",
        // Charge: hold policies, authored beside the verb.
        "Hang", "Release", "Decay", "Bank", "Spend", "Readout", "Movement", "MovementSpeed", "Into",
        "Counts");

    // ======================== PER-COMPILE STATE ========================
    private final String abilityId;
    private final AbilityKey ownerKey;
    private final int abilityIndex;
    private final int maxLevel;
    private final List<String> errors;

    /** Authored {@code @Params}, name to term id. The term decides what a param may hold. */
    private final Object2IntMap<String> params = new Object2IntLinkedOpenHashMap<>();

    private final StringBuilder path = new StringBuilder();
    private final IntArrayList pathMarks = new IntArrayList();

    private ProgramBuilder builder;

    /**
     * The move's builder, which {@link #block} does not swap out. Cast-scratch slots must be claimed
     * here: a nested block's throwaway builder would hand out indices into a scratch sized for the move.
     */
    private ProgramBuilder moveBuilder;

    private int moveIndex;
    private String moveName = "";
    /**
     * The button this move binds, interned. Read at build to reserve aim-key slots when the button's
     * {@code InputPolicy} remembers the press-time look; without slots the seed is a silent no-op.
     */
    private int moveBoundInput = Inputs.NONE;
    private int windowSeq;
    /** Names the anonymous terms a product mints. */
    private int foldSeq;

    /** File-level {@code Resources}, paid at the head of every move. */
    @Nullable
    private BsonDocument abilityResources;

    /** File-level {@code Finally}, run when any of the file's moves ends. */
    @Nullable
    private BsonValue abilityTeardown;

    /**
     * File-level {@code Tasks}: named option lists a {@code Selector} draws from. Top-level so a mod's
     * key-addressed merge can reach them (e.g. {@code "Tasks": { "+RctTasks": [ … ] }}).
     */
    @Nullable
    private BsonDocument abilityTasks;

    /** The ability's interned tags, matched by tag cooldowns. */
    private IntSet tags = IntSets.EMPTY_SET;

    /** File-level {@code "Exclusive"}; every move inherits it and may override. */
    private boolean abilityExclusive;

    /** File-level {@code "Lane"}; every move inherits it and may override. */
    private int abilityLane = CastLanes.MAIN;

    /** File-level {@code "Rules"}; every move inherits it and may override. */
    private CastRules abilityRules = CastRules.NONE;

    /** Value tag sets keyed by the structural tags that produced them, so equal sets are shared. */
    private final Object2ObjectMap<String, IntSet> valueTags = new Object2ObjectLinkedOpenHashMap<>();

    /**
     * What the move being compiled must be able to afford, in authored order. Held here, not on the
     * builder, because {@link #block} swaps in a throwaway builder and upkeeps inside it must still gate.
     */
    private final List<ICost> requirements = new ArrayList<>();

    /**
     * Depth inside blocks the cast may skip; zero is the certain path. A depth, not a flag, so a
     * channel behind an {@code If} stops gating without knowing about the branch.
     */
    private int conditional;

    /** The {@code Level} term, kept so baking can evaluate it without a context. */
    private final int levelTermId;

    private static final int MAX_SPLICE_DEPTH = 8;

    /** Bundles currently being spliced, outermost first; cycles are detected against it. */
    private final List<String> splicing = new ArrayList<>();

    /**
     * Param bindings for nested compiles (bundles, constructs), innermost last. The innermost scope is
     * consulted alone, so a bundle's meaning never depends on which file spliced it.
     */
    private final List<Object2IntMap<String>> paramScopes = new ArrayList<>();

    /** Label of each scope for diagnostics, e.g. {@code "bundle #Chant"}. */
    private final List<String> scopeLabels = new ArrayList<>();

    /** Action-list params of bundles being spliced, innermost last, consulted innermost-alone. */
    private final List<BlockScope> blockScopes = new ArrayList<>();

    /** Distinguishes two splices of one bundle in one file. Deterministic, so a reload reuses ids. */
    private int spliceSeq;

    /**
     * Depth inside a bind condition. Binds resolve before any cast exists, so {@link #formula} must
     * not route their values through cast scratch; it binds them a stage later instead.
     */
    private int binding;

    private AbilityCompiler(AbilityKey owner, int maxLevel, List<String> errors)
    {
        this.abilityId = owner.name();
        this.ownerKey = owner;
        this.abilityIndex = owner.index();
        this.maxLevel = maxLevel;
        this.errors = errors;
        this.levelTermId = AbilityVocabulary.termId("Level");
        this.params.defaultReturnValue(-1);
    }

    // ======================== ENTRY POINTS ========================
    /**
     * Compiles every ability and every mod, and publishes both. Mod targeting is resolved here against
     * the abilities just compiled, so a runtime variant resolve only intersects int arrays.
     *
     * @return how many programs came out
     */
    public static int compileAll(Collection<AbilityAsset> assets, Collection<AbilityModAsset> modAssets)
    {
        List<ProgramRegistry.Compiled> compiled = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int failed = 0;

        // Gathered across assets and installed once: the watcher index is global.
        List<Unlocks.Gated> gated = new ArrayList<>();

        // Union of experience moments any asset earns from; lets tap sites for unused moments reject free.
        long earnedKinds = 0L;

        TagBits.beginLoad();
        StructuralTags.resetSeen();
        // Cleared per load (not at install) so a reload dropping the last declarer publishes an empty table.
        Gestures.beginLoad();
        Modifiers.beginLoad();

        for (AbilityAsset asset : assets)
        {
            if (asset == null || asset.getId() == null || asset.getId().isEmpty() || asset.isAbstract()) continue;

            errors.clear();
            ProgramRegistry.Compiled result = AbilityMoveCompiler.compile(asset, errors);
            if (!errors.isEmpty())
            {
                failed++;
                for (String error : errors)
                    LOGGER.atWarning().log("ability '%s': %s", asset.getId(), error);
            }
            if (result != null)
            {
                compiled.add(result);
                collectGates(result, gated);
                earnedKinds |= result.leveling().tapMask();
            }
        }

        // Records the source documents variants merge onto; must precede the warm pass below.
        VariantRegistry.onAbilitiesCompiled();

        List<AbilityMod> mods = new ArrayList<>();
        for (AbilityModAsset asset : modAssets)
        {
            if (asset == null || asset.getId() == null || asset.getId().isEmpty() || asset.isAbstract()) continue;

            errors.clear();
            AbilityMod mod = AbilityMod.compile(asset, ModRegistry.IDS.intern(asset.getId()), errors);
            for (String error : errors)
                LOGGER.atWarning().log("ability mod '%s': %s", asset.getId(), error);
            if (mod != null) mods.add(mod);
        }

        ModRegistry.install(mods, compiled);

        // Mods declaring a gesture or experience moment must compile inside the load window, since
        // those tables are installed below and never republished. Other mods compile lazily on cast.
        List<ProgramRegistry.Compiled> warmed = new ArrayList<>();
        VariantRegistry.warm(mods, compiled, warmed);
        for (ProgramRegistry.Compiled variant : warmed)
            earnedKinds |= variant.leveling().tapMask();

        // All projection bits are claimed now: refresh earlier masks once and close the table. Later
        // matchers naming a new tag take the IntSet path.
        TagBits.reproject();
        TagBits.seal();

        // Authored fields no structural tag reaches, so no tag matcher can modify them.
        List<String> undeclared = StructuralTags.undeclared();
        if (!undeclared.isEmpty())
        {
            LOGGER.atInfo().log("%d authored fields carry no structural tag, so no tag matcher can"
                + " reach them: %s", undeclared.size(), String.join(", ", undeclared));
        }

        // Gates, gestures, modifiers and earned kinds install BEFORE ProgramRegistry.install, so nothing
        // reads a published program against the previous load's tables.
        Unlocks.install(gated);
        for (Unlocks.Gated stuck : Unlocks.unreachable(gated))
        {
            LOGGER.atWarning().log("ability '%s': the Unlock on %s watches nothing and is not polled,"
                + " so it can never open", stuck.abilityId(),
                stuck.isAbility() ? "the ability" : "move " + stuck.moveIndex());
        }

        Gestures.install();
        Modifiers.install();

        Progression.installDeclaredKinds(earnedKinds);

        ProgramRegistry.install(compiled);
        // After install: tag-based witness rules resolve against the table just published, whatever
        // order plugins registered them in.
        Witnessing.refresh();
        // After install, so warmed variants adopt the new epoch instead of being dropped as stale.
        VariantRegistry.sealWarm();
        Unlocking.installDataObservers();
        LOGGER.atInfo().log("ability: compiled %d abilities (%d had errors), %d unlock gates,"
                + " %d experience moments earned from",
            compiled.size(), failed, gated.size(), Long.bitCount(earnedKinds));
        return compiled.size();
    }

    /** Pulls one ability's gates out into the flat watcher list. */
    private static void collectGates(ProgramRegistry.Compiled compiled, List<Unlocks.Gated> out)
    {
        UnlockGates gates = compiled.gates();
        if (gates.isEmpty()) return;

        if (!gates.ability().isOpen())
            out.add(new Unlocks.Gated(compiled.key(), Unlocks.ABILITY, gates.ability()));

        long mask = gates.gatedMask();
        while (mask != 0L)
        {
            int move = Long.numberOfTrailingZeros(mask);
            mask &= mask - 1;
            out.add(new Unlocks.Gated(compiled.key(), move, gates.move(move)));
        }
    }

    // ======================== A COMPILER OF ONE'S OWN ========================
    /**
     * A compiler for a non-ability owner (a construct) using the same grammar. Every body compiled
     * through one instance shares its params, so {@code @Radius} means the same in spawn and pulse.
     */
    public static AbilityCompiler forOwner(String ownerId, int maxLevel, List<String> errors) {
        return new AbilityCompiler(AbilityKey.intern(ownerId), Math.max(1, maxLevel), errors);
    }

    /**
     * The compiler for one ability file, used only by {@link AbilityMoveCompiler}. Unclamped, unlike
     * {@link #forOwner}: the levelling tables are baked to the asset's declared cap.
     */
    static AbilityCompiler forAsset(String abilityId, int maxLevel, List<String> errors) {
        return new AbilityCompiler(AbilityKey.define(abilityId), maxLevel, errors);
    }

    /** File-level settings every move reads. Called once, before the first move compiles. */
    void openAbility(@Nullable BsonDocument resources, @Nullable BsonValue teardown, IntSet tags,
                     @Nullable BsonDocument tasks, boolean exclusive, int lane, CastRules rules)
    {
        this.abilityResources = resources;
        this.abilityTeardown = teardown;
        this.tags = tags != null ? tags : IntSets.EMPTY_SET;
        this.abilityTasks = tasks;
        this.abilityExclusive = exclusive;
        this.abilityLane = lane;
        this.abilityRules = rules != null ? rules : CastRules.NONE;
    }

    /**
     * File-wide tables a move's compile reports into (bind rows, up-front payment), implemented by
     * {@link AbilityMoveCompiler}. Both facts are only known mid-compile of the move.
     */
    public interface MoveHost
    {
        /**
         * Reads the move's bind ({@code Interaction}, {@code When}, {@code State}, ...) and records the row.
         *
         * @return the interned base button, or {@link Inputs#NONE} when the move binds nothing
         */
        int readBind(@Nullable BsonDocument config, String name, int index);

        /** Records that this move's own {@code Resources} hold something paid at activation. */
        void paysUpFront(String moveName);
    }

    /** Compiles one body as a full program with its own cast scratch. May park. */
    public Program program(@Nullable BsonValue entries, String where)
    {
        compileBody(entries, where);
        return this.builder.build(this.abilityId, this.abilityIndex, this.tags, this.requirements);
    }

    /** Compiles {@code entries} into a fresh move builder. */
    private void compileBody(@Nullable BsonValue entries, String where)
    {
        this.builder = new ProgramBuilder();
        this.moveBuilder = this.builder;
        this.requirements.clear();
        this.windowSeq = 0;

        push(where);
        try
        {
            compileList(Bson.asList(entries));
        }
        finally
        {
            pop();
        }
    }

    /**
     * Compiles one body as a block that may not wait (a pulse, a state transition, an end handler).
     * Values bind a stage later, since these have no cast scratch of their own.
     */
    public ActionList blockOf(@Nullable BsonValue entries, String where)
    {
        if (this.builder == null)
        {
            this.builder = new ProgramBuilder();
            this.moveBuilder = this.builder;
        }

        this.binding++;
        try
        {
            return block(entries, where, Reach.CONDITIONAL);
        }
        finally
        {
            this.binding--;
        }
    }

    /**
     * Opens a stretch of values that belong to no program (a construct's param defaults, lifetime,
     * pulse). They must not claim cast scratch; they bind a stage later and read inputs live.
     */
    @Override
    public void beginDetached() {
        this.binding++;
    }

    @Override
    public void endDetached() {
        this.binding--;
    }

    public int ownerIndex() {
        return this.abilityIndex;
    }

    public AbilityKey ownerKey() {
        return this.ownerKey;
    }

    /**
     * Compiles a standalone instruction list (a marker's reaction). A full {@link Program} so it has
     * its own cast scratch; it may not park, since it runs inside another dispatch.
     *
     * @param extraKeys data key ids to declare on top of whatever the instructions declare
     * @return the program, or {@link Program#EMPTY} when it could not be built
     */
    public static Program compileProgram(String ownerId, int maxLevel, @Nullable BsonDocument params,
                                         @Nullable BsonValue entries, @Nullable int[] extraKeys,
                                         String where, List<String> errors)
    {
        AbilityCompiler compiler = new AbilityCompiler(AbilityKey.intern(ownerId), Math.max(1, maxLevel), errors);
        compiler.params(params);
        compiler.compileBody(entries, where);

        Program program = compiler.builder.build(ownerId, compiler.abilityIndex, IntSets.EMPTY_SET, null, extraKeys);
        for (int pc = 0; pc < program.length(); pc++)
        {
            if (!(program.at(pc) instanceof Parking)) continue;
            errors.add(where + ": cannot hold something that waits — a reaction runs inside the event"
                + " it is reacting to, and there is no program counter to come back to");
            return Program.EMPTY;
        }
        return program;
    }

    /**
     * Compiles one move of an ability file, for {@link AbilityMoveCompiler}.
     *
     * @param config the move's own object (resources, bind), or null for the bare list form
     */
    Program compileMove(String where, int index, String name, @Nullable BsonDocument config,
                        List<BsonValue> entries, MoveHost host)
    {
        this.builder = new ProgramBuilder();
        this.moveBuilder = this.builder;
        this.moveIndex = index;
        this.moveName = name;
        this.moveBoundInput = Inputs.NONE;
        this.windowSeq = 0;
        this.requirements.clear();

        push(where);
        try
        {
            // Read from inside the move's compile so bind conditions carry this move's field path
            // (a move-scoped modifier reaches its gate too).
            this.moveBoundInput = host.readBind(config, name, index);
            readDefaultDirection(config);
            this.builder.setExclusive(Bson.bool(config, "Exclusive", this.abilityExclusive));
            this.builder.setLane(readLane(config, this.abilityLane));
            // Move rules override the file's per key; a key written empty clears it.
            this.builder.setRules(CastRules.compile(config != null ? Bson.get(config, "Rules") : null,
                this.abilityRules, this));
            compileDeclaredResources(config != null ? Bson.doc(config, "Resources") : null, host);
            compileList(entries);
            this.builder.setTeardown(compileTeardown(config != null ? Bson.get(config, "Finally") : null));
        }
        finally
        {
            pop();
        }
        return this.builder.build(this.abilityId, this.abilityIndex, this.tags, this.requirements,
            aimKeysFor(this.moveBoundInput));
    }

    /**
     * Aim keys to reserve when the move's button has an aiming {@code InputPolicy}: the press settles
     * for some ticks, so {@code AbilitySystems.seedAim} stamps the press-time look into these slots.
     * Null for ordinary buttons.
     */
    @Nullable
    private static int[] aimKeysFor(int input)
    {
        if (input == Inputs.NONE || !InputPolicyRegistry.any()) return null;

        InputPolicy policy = InputPolicyRegistry.of(input);
        if (policy == null || !policy.aims()) return null;

        return new int[] {
            Keys.AIM_X.id(), Keys.AIM_Y.id(), Keys.AIM_Z.id(),
            Keys.AIM_LEVEL.id(), Keys.AIM_UP.id(), Keys.AIM_DOWN.id()
        };
    }

    /**
     * Reads {@code "DefaultDirection"}: the direction every {@code Dir.} read in the cast sees when the
     * press carried no movement key. Absent means {@code None}; a misspelling is a load error.
     *
     * <pre>
     * "AirDash": { "Interaction": "Dodge", "DefaultDirection": "Forward", "Do": [ … ] }
     * </pre>
     */
    private void readDefaultDirection(@Nullable BsonDocument config)
    {
        if (config == null || !Bson.has(config, "DefaultDirection")) return;

        MovementDirection direction = Bson.enumOf(MovementDirection.class, config, "DefaultDirection");
        if (direction == null)
        {
            error("DefaultDirection", Bson.badWord(Bson.str(config, "DefaultDirection", ""),
                "movement direction", "Forward", "Back", "Left", "Right",
                "ForwardLeft", "ForwardRight", "BackLeft", "BackRight"));
            return;
        }
        this.builder.setDefaultDirection(direction);
    }

    /** Reads {@code "Lane"} (file or move), else {@code fallback}. An unknown spelling is an error. */
    int readLane(@Nullable BsonDocument config, int fallback)
    {
        if (config == null || !Bson.has(config, "Lane")) return fallback;

        String authored = Bson.str(config, "Lane", "");
        int lane = CastLanes.of(authored);
        if (lane < 0)
        {
            error("Lane", Bson.badWord(authored, "cast lane", CastLanes.ACCEPTED));
            return fallback;
        }
        return lane;
    }

    /**
     * Compiles what runs when the cast ends, however it ended: the move's {@code Finally}, then the
     * file's (both apply; inside-out). A nested block, so it may not wait, and its costs never gate.
     */
    private ActionList compileTeardown(@Nullable BsonValue moveTeardown)
    {
        ActionList fromMove = block(moveTeardown, "Finally");
        ActionList fromAbility = block(this.abilityTeardown, "Finally");
        if (fromAbility.isEmpty()) return fromMove;
        if (fromMove.isEmpty()) return fromAbility;

        IAction[] both = new IAction[fromMove.size() + fromAbility.size()];
        for (int i = 0; i < fromMove.size(); i++)
            both[i] = fromMove.at(i);
        for (int i = 0; i < fromAbility.size(); i++)
            both[fromMove.size() + i] = fromAbility.at(i);
        return ActionList.of(both);
    }

    /**
     * Emits the file's and the move's declared {@code Resources} (both apply) as one instruction at
     * the head of the program, paid at activation. Resources written inside the action list are
     * checked at activation but paid where they stand. Cooldowns arm at cast end either way
     * ({@link ICost#paysAtEnd}).
     */
    private void compileDeclaredResources(@Nullable BsonDocument moveResources, MoveHost host)
    {
        ICost[] fromAbility = Costs.compileBlock(this.abilityResources, this, true);
        ICost[] fromMove = Costs.compileBlock(moveResources, this, false);
        if (fromAbility.length == 0 && fromMove.length == 0) return;

        // Only the move's own block feeds the supersede diagnostic; file-wide costs would flag every move.
        for (ICost cost : fromMove)
        {
            if (cost.paysAtEnd()) continue;
            host.paysUpFront(this.moveName);
            break;
        }

        ICost[] all = new ICost[fromAbility.length + fromMove.length];
        System.arraycopy(fromAbility, 0, all, 0, fromAbility.length);
        System.arraycopy(fromMove, 0, all, fromAbility.length, fromMove.length);

        this.builder.emit(new Costs(all));
        require(all);
    }

    // ======================== PARAMS ========================
    /**
     * Reads {@code Params}. Each param is a scalar, a per-level array (short tables hold their last
     * value), or a formula ({@code "@Base * Level"}, {@code "20 + Stat.Max.Health * 0.1"}).
     *
     * <ul>
     * <li>A formula over levels and params folds to a {@link ParamTerm}; one reading anything live
     *     becomes a {@link ValueTerm} resolved where mentioned.</li>
     * <li>Compiled detached: params belong to no move, so they must not claim cast scratch.</li>
     * <li>Order-independent: params are compiled in dependency order.</li>
     * </ul>
     * <p>Call before compiling anything through this compiler.
     */
    public void params(@Nullable BsonDocument authored)
    {
        if (authored == null) return;

        push("Params");
        beginDetached();
        try
        {
            for (String name : paramOrder(authored, null))
            {
                Term term = paramTerm(authored.get(name), name);
                // Ability-qualified name, so two abilities may both have "@Damage".
                this.params.put(name, AbilityVocabulary.registerTerm(paramTermName(name), term));
            }
        }
        finally
        {
            endDetached();
            pop();
        }
    }

    /** One authored param as a term. Numbers and arrays stay plain tables (no field path, no tags). */
    private Term paramTerm(@Nullable BsonValue authored, String name)
    {
        if (authored == null || authored.isNull()) return new ParamTerm(new float[] { 0.0f });
        if (authored.isNumber() || authored.isArray())
        {
            float[] table = levelTable(authored, name);
            return new ParamTerm(table != null ? table : new float[] { 0.0f });
        }

        Value value = value(authored, name, 0.0f);
        return value.isBaked() ? new ParamTerm(bake(value)) : new ValueTerm(value);
    }

    /**
     * Dependency order for a {@code Params} block: a param before whoever mentions it. An override in
     * {@code overrides} (a bundle's {@code Set}) severs the edge, since it compiles in the caller's
     * scope. A cycle is reported once and its members still compile, to avoid cascading errors.
     */
    private List<String> paramOrder(BsonDocument authored, @Nullable BsonDocument overrides)
    {
        List<String> names = new ArrayList<>(authored.size());
        for (String name : authored.keySet())
        {
            if (!Bson.isComment(name)) names.add(name);
        }

        List<String> ordered = new ArrayList<>(names.size());
        java.util.Set<String> done = new HashSet<>();
        java.util.Set<String> open = new java.util.LinkedHashSet<>();
        for (String name : names)
            visitParam(name, authored, overrides, names, ordered, done, open);
        return ordered;
    }

    /** Depth-first, emitting a param once every param it mentions has been emitted. */
    private void visitParam(String name, BsonDocument authored, @Nullable BsonDocument overrides,
                            List<String> names, List<String> ordered,
                            java.util.Set<String> done, java.util.Set<String> open)
    {
        if (done.contains(name)) return;
        if (!open.add(name))
        {
            error(name, "'@" + name + "' is defined in terms of itself, through "
                + String.join(" -> ", open));
            return;
        }

        BsonValue value = authored.get(name);
        boolean overridden = overrides != null && overrides.containsKey(name)
            && !overrides.get(name).isNull();
        if (!overridden && value != null && value.isString())
        {
            for (String referenced : mentionedParams(value.asString().getValue()))
            {
                if (names.contains(referenced))
                    visitParam(referenced, authored, overrides, names, ordered, done, open);
            }
        }

        open.remove(name);
        if (done.add(name)) ordered.add(name);
    }

    /** Every {@code @Name} a formula mentions, scanned from the text (the parser resolves too early). */
    private static List<String> mentionedParams(String formula)
    {
        List<String> out = new ArrayList<>(2);
        for (int i = 0; i < formula.length(); i++)
        {
            if (formula.charAt(i) != '@') continue;

            int end = i + 1;
            while (end < formula.length() && isNameChar(formula.charAt(end)))
                end++;
            if (end > i + 1) out.add(formula.substring(i + 1, end));
            i = end - 1;
        }
        return out;
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '.';
    }

    private String paramTermName(String param) {
        return this.abilityId + "@" + param;
    }

    @Nullable
    private float[] levelTable(BsonValue authored, String name)
    {
        if (authored.isNumber()) return new float[] { (float) authored.asNumber().doubleValue() };
        if (authored.isArray())
        {
            List<BsonValue> values = authored.asArray().getValues();
            float[] table = new float[Math.max(1, values.size())];
            for (int i = 0; i < values.size(); i++)
                table[i] = Bson.asFloat(values.get(i), 0.0f);
            return table;
        }
        error(name, "a number is a scalar, a per-level array, or a formula string");
        return null;
    }

    // ======================== BUNDLES ========================
    /**
     * Splices a bundle's instructions into this program at compile time, with its params bound to what
     * the caller set. Nothing survives to runtime.
     *
     * <ul>
     * <li>{@code Params} entries are numbers and bind as terms.</li>
     * <li>{@code Names} entries are text (effect, animation, sound) substituted into the instructions
     *     before they compile.</li>
     * <li>{@code Blocks} entries are action lists, spliced where {@code ^Name} appears.</li>
     * </ul>
     */
    private void splice(String bundleId, @Nullable BsonValue authoredSet)
    {
        BundleAsset bundle = BundleAsset.of(bundleId);
        if (bundle == null)
        {
            error("#" + bundleId, "no bundle by that name is loaded");
            return;
        }
        if (this.splicing.contains(bundleId))
        {
            error("#" + bundleId, "splices itself, through " + String.join(" -> ", this.splicing));
            return;
        }
        if (this.splicing.size() >= MAX_SPLICE_DEPTH)
        {
            error("#" + bundleId, "bundles are nested more than " + MAX_SPLICE_DEPTH + " deep");
            return;
        }

        BsonDocument set = Bson.asDoc(authoredSet);
        BsonDocument params = bundle.params();
        BsonDocument names = bundle.names();
        BsonDocument blocks = bundle.blocks();
        reportUnknownSets(bundleId, set, params, names, blocks);

        this.spliceSeq++;
        // Bound before the scope is pushed, so the caller's expressions read the caller's params.
        Object2IntMap<String> bound = bindParams(bundleId, params, set);
        Map<String, String> textual = Names.bind(names, set);
        BlockScope slots = bindBlocks(blocks, set, this.paramScopes.size(), textual);

        BsonValue instructions = bundle.instructions();
        if (instructions == null || instructions.isNull()) return;

        this.splicing.add(bundleId);
        pushParams("bundle #" + bundleId, bound);
        this.blockScopes.add(slots);
        push("#" + bundleId);
        try
        {
            compileList(Bson.asList(Names.substitute(instructions, textual)));
        }
        finally
        {
            pop();
            this.blockScopes.remove(this.blockScopes.size() - 1);
            popParams();
            this.splicing.remove(this.splicing.size() - 1);
        }
    }

    // ======================== BLOCK SLOTS ========================
    /**
     * One splice's action-list params. {@code paramDepth} is the caller's scope depth: a caller's list
     * must compile against the caller's params, a default against the bundle's.
     */
    private record BlockScope(Set<String> declared, Map<String, BsonValue> slots, Set<String> fromCaller,
                              int paramDepth) {}

    /**
     * Reads the bundle's {@code Blocks}, caller's lists winning over defaults. {@code names} is
     * substituted into defaults only; a caller's list is the caller's own writing.
     */
    private BlockScope bindBlocks(@Nullable BsonDocument blocks, @Nullable BsonDocument set, int paramDepth,
                                  Map<String, String> names)
    {
        if (blocks == null || blocks.isEmpty()) return new BlockScope(Set.of(), Map.of(), Set.of(), paramDepth);

        Set<String> declared = new HashSet<>();
        Map<String, BsonValue> bound = new HashMap<>();
        Set<String> authored = new HashSet<>();
        for (Map.Entry<String, BsonValue> slot : blocks.entrySet())
        {
            String name = slot.getKey();
            if (Bson.isComment(name)) continue;
            declared.add(name);

            BsonValue supplied = set != null ? set.get(name) : null;
            if (supplied != null && !supplied.isNull())
            {
                bound.put(name, supplied);
                authored.add(name);
            }
            else if (slot.getValue() != null && !slot.getValue().isNull())
            {
                bound.put(name, Names.substitute(slot.getValue(), names));
            }
        }
        return new BlockScope(declared, bound, authored, paramDepth);
    }

    /**
     * Splices a bundle's block slot inline where the bundle wrote {@code ^Name}. A caller's list
     * compiles with the bundle's param and block scopes unwound, so its {@code @Damage} and
     * {@code ^OnHit} mean the caller's, never the bundle's.
     */
    private void spliceBlock(String name)
    {
        if (this.blockScopes.isEmpty())
        {
            error("^" + name, "block slots only exist inside a bundle; nothing is being spliced here");
            return;
        }

        BlockScope scope = this.blockScopes.get(this.blockScopes.size() - 1);
        BsonValue list = scope.slots().get(name);
        if (list == null)
        {
            // Declared but unfilled is fine; undeclared is a typo.
            if (!scope.declared().contains(name))
            {
                error("^" + name, "is not a block of this bundle — declare it in Blocks");
            }
            return;
        }

        if (!scope.fromCaller().contains(name))
        {
            compileBlockList(list, name);
            return;
        }

        // Unwind to the caller's scope while its list compiles.
        List<Object2IntMap<String>> params = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        while (this.paramScopes.size() > scope.paramDepth())
        {
            params.add(this.paramScopes.remove(this.paramScopes.size() - 1));
            labels.add(this.scopeLabels.remove(this.scopeLabels.size() - 1));
        }
        BlockScope inner = this.blockScopes.remove(this.blockScopes.size() - 1);
        try
        {
            compileBlockList(list, name);
        }
        finally
        {
            this.blockScopes.add(inner);
            for (int i = params.size() - 1; i >= 0; i--)
            {
                this.paramScopes.add(params.get(i));
                this.scopeLabels.add(labels.get(i));
            }
        }
    }

    /** A slot's list is an ordinary action list; a single entry may skip the brackets. */
    private void compileBlockList(BsonValue list, String name)
    {
        push("^" + name);
        try
        {
            if (list.isArray()) compileList(Bson.asList(list));
            else compileEntry(list);
        }
        finally
        {
            pop();
        }
    }

    // ======================== SCOPES ========================
    /**
     * Opens a param scope (a bundle splice, or a construct's body compiled from outside this class).
     *
     * @param label names the scope in diagnostics
     * @param scope param name to term id
     */
    public void pushParams(String label, Object2IntMap<String> scope)
    {
        this.scopeLabels.add(label);
        this.paramScopes.add(scope);
    }

    public void popParams()
    {
        this.paramScopes.remove(this.paramScopes.size() - 1);
        this.scopeLabels.remove(this.scopeLabels.size() - 1);
    }

    /** Reports {@code Set} entries naming nothing the bundle declared. */
    private void reportUnknownSets(String bundleId, @Nullable BsonDocument set,
                                   @Nullable BsonDocument params, @Nullable BsonDocument names,
                                   @Nullable BsonDocument blocks)
    {
        if (set == null) return;

        for (String key : set.keySet())
        {
            if (Bson.isComment(key)) continue;
            if (params != null && params.containsKey(key)) continue;
            if (names != null && names.containsKey(key)) continue;
            if (blocks != null && blocks.containsKey(key)) continue;
            error("#" + bundleId, "'" + key + "' is not a param of that bundle");
        }
    }

    /**
     * Binds the bundle's numeric params, caller's values winning over defaults. Level-only caller values
     * fold to a {@link ParamTerm} so bundle formulas stay bakeable. Defaults compile inside the scope
     * being built (they mean the bundle's params); caller values compile in the caller's scope.
     */
    private Object2IntMap<String> bindParams(String bundleId, @Nullable BsonDocument params,
                                             @Nullable BsonDocument set)
    {
        Object2IntMap<String> scope = new Object2IntOpenHashMap<>();
        scope.defaultReturnValue(-1);
        if (params == null) return scope;

        for (String name : paramOrder(params, set))
        {
            BsonValue authored = set != null ? set.get(name) : null;
            Term term;
            if (authored == null || authored.isNull())
            {
                pushParams("bundle #" + bundleId, scope);
                try
                {
                    term = paramTerm(params.get(name), name);
                }
                finally
                {
                    popParams();
                }
            }
            else
            {
                Value value = value(authored, name, 0.0f);
                term = value.isBaked() ? new ParamTerm(bake(value)) : new ValueTerm(value);
            }
            // Named per splice site, so two uses of one bundle never share a binding.
            scope.put(name, AbilityVocabulary.registerTerm(spliceTermName(bundleId, name), term));
        }
        return scope;
    }

    /** A baked value as a level table. */
    private float[] bake(Value value)
    {
        float[] table = new float[this.maxLevel];
        for (int level = 1; level <= this.maxLevel; level++)
            table[level - 1] = value.bakedAt(level);
        return table;
    }

    /** Deterministic per splice site, so a reload replaces its own entries rather than growing. */
    private String spliceTermName(String bundleId, String param) {
        return this.abilityId + "#" + bundleId + "#" + this.spliceSeq + "@" + param;
    }

    // ======================== INSTRUCTIONS ========================
    private void compileList(List<BsonValue> entries)
    {
        for (int i = 0; i < entries.size(); i++)
        {
            push("[" + i + "]");
            try
            {
                compileEntry(entries.get(i));
            }
            finally
            {
                pop();
            }
        }
    }

    /** One entry: a bare verb string, or an object whose single non-reserved key is the verb. */
    private void compileEntry(BsonValue node)
    {
        if (node.isString())
        {
            dispatch(node.asString().getValue(), null, Bson.EMPTY_DOC);
            return;
        }
        if (!node.isDocument())
        {
            error("an entry is a verb name, or an object of the form { \"<Verb>\": … }");
            return;
        }

        BsonDocument entry = node.asDocument();
        String verb = verbOf(entry);
        if (verb == null) return;

        dispatch(verb, entry.get(verb), entry);
    }

    /** The single non-reserved key, else {@link #reservedVerbOf}. Reports none or several. */
    @Nullable
    private String verbOf(BsonDocument entry)
    {
        String found = null;
        for (Map.Entry<String, BsonValue> field : entry.entrySet())
        {
            if (RESERVED.contains(field.getKey()) || Bson.isComment(field.getKey())) continue;
            if (found != null)
            {
                error("an entry names one verb, but both '" + found + "' and '" + field.getKey()
                    + "' are present");
                return null;
            }
            found = field.getKey();
        }
        if (found == null) found = reservedVerbOf(entry);
        if (found == null) error("entry names no verb");
        return found;
    }

    /**
     * The one reserved key that is also a registered verb ({@code Movement}, {@code Fail}). Only run
     * when no ordinary verb was found, so such a word is a modifier beside another verb and a verb when
     * alone. Dropping it from {@link #RESERVED} instead would break {@code Charge} + {@code Movement}.
     */
    @Nullable
    private String reservedVerbOf(BsonDocument entry)
    {
        String found = null;
        for (Map.Entry<String, BsonValue> field : entry.entrySet())
        {
            if (Bson.isComment(field.getKey())) continue;
            if (AbilityVocabulary.action(field.getKey()) == null) continue;
            if (found != null)
            {
                error("an entry names one verb, but both '" + found + "' and '" + field.getKey()
                    + "' are present");
                return null;
            }
            found = field.getKey();
        }
        return found;
    }

    private void dispatch(String verb, @Nullable BsonValue body, BsonDocument entry)
    {
        // "#Chant" or { "#Chant": { <Set> } } splices a bundle.
        if (verb.charAt(0) == '#')
        {
            splice(verb.substring(1), body);
            return;
        }

        // "^OnHit" runs a bundle's block slot; it takes no arguments.
        if (verb.charAt(0) == '^')
        {
            spliceBlock(verb.substring(1));
            return;
        }

        AbilityVocabulary.ActionBuilder action = AbilityVocabulary.action(verb);
        if (action == null)
        {
            error(verb, "unknown verb");
            return;
        }

        push(verb);
        try
        {
            action.build(body, entry, this);
        }
        catch (RuntimeException e)
        {
            error("failed to compile: " + e);
        }
        finally
        {
            pop();
        }
    }

    // ======================== COMPILE SURFACE ========================
    @Override
    @Nullable
    public BsonValue task(String name)
    {
        return this.abilityTasks != null && name != null ? this.abilityTasks.get(name) : null;
    }

    @Override
    public String abilityId() {
        return this.abilityId;
    }

    @Override
    public String moveName() {
        return this.moveName;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Ignored off the certain path: a cost that may never be reached must not gate the cast.
     */
    @Override
    public void require(ICost... costs)
    {
        if (this.conditional > 0) return;

        for (ICost cost : costs)
        {
            if (cost != null) this.requirements.add(cost);
        }
    }

    @Override
    public int emit(IAction action) {
        return this.builder.emit(action);
    }

    @Override
    public int next() {
        return this.builder.next();
    }

    @Override
    public void tag(int pc, String name) {
        this.builder.tag(pc, name);
    }

    @Override
    public int window() {
        return ++this.windowSeq;
    }

    @Override
    public void inline(@Nullable BsonValue authored)
    {
        if (authored == null || authored.isNull()) return;

        // Inlined lists are arms (Then/Else, charge crossings), so their costs must not gate.
        this.conditional++;
        try
        {
            compileList(Bson.asList(authored));
        }
        finally
        {
            this.conditional--;
        }
    }

    /**
     * Compiles a nested block into a throwaway builder. A nested block has no program counter, so
     * anything that parks is a load error. {@code reach} only decides whether its costs gate activation.
     */
    @Override
    public ActionList block(@Nullable BsonValue authored, String fieldName, Reach reach)
    {
        if (authored == null || authored.isNull()) return ActionList.EMPTY;

        ProgramBuilder outer = this.builder;
        this.builder = new ProgramBuilder();
        if (reach != Reach.CERTAIN) this.conditional++;
        push(fieldName);
        try
        {
            compileList(Bson.asList(authored));
            // Costs were already recorded against the move; only the instructions are read.
            Program nested = this.builder.build(this.abilityId, this.abilityIndex, IntSets.EMPTY_SET, null);

            IAction[] actions = new IAction[nested.length()];
            for (int i = 0; i < actions.length; i++)
            {
                actions[i] = nested.at(i);
                if (actions[i] instanceof Parking)
                {
                    error("'" + fieldName + "' cannot hold something that waits — a phase needs a"
                        + " program counter, and a nested block has none");
                    return ActionList.EMPTY;
                }
            }
            return ActionList.of(actions);
        }
        finally
        {
            pop();
            if (reach != Reach.CERTAIN) this.conditional--;
            this.builder = outer;
        }
    }

    // ======================== VALUES ========================
    /**
     * Resolves an authored number (scalar, per-level array, or formula). The result carries the
     * field's path so modifiers can reach it.
     */
    @Override
    public Value value(@Nullable BsonValue authored, String fieldName, float fallback, @Nullable String... tags)
    {
        long fieldPath = FieldPath.of(this.abilityIndex, this.moveIndex, FieldPath.FIELDS.intern(fieldName));

        IntSet valueTags = valueTags(tags);
        long mask = TagBits.of(valueTags);
        IntSet native_ = valueTags.isEmpty() ? null : valueTags;

        // Every well-formed shape carries path and tags, including an omitted key resting at its
        // default, so modifiers reach defaults too. Only a malformed number is pathless.
        if (authored == null || authored.isNull())
            return watch(Value.constant(fieldPath, mask, native_, fallback));
        if (authored.isNumber())
        {
            return watch(Value.constant(fieldPath, mask, native_,
                (float) authored.asNumber().doubleValue()));
        }

        if (authored.isArray())
        {
            float[] table = levelTable(authored, fieldName);
            return table == null
                ? Value.constant(fallback)
                : watch(Value.baked(fieldPath, mask, native_, Stage.LEVEL, expand(table), (byte) 0, null));
        }
        if (authored.isString())
            return formula(authored.asString().getValue(), fieldPath, mask, native_, fieldName, fallback);

        error(fieldName, "a number is a scalar, a per-level array, or a formula string");
        return Value.constant(fallback);
    }

    /** The ability's tags unioned with the call site's structural tags, cached per combination. */
    private IntSet valueTags(@Nullable String[] extra)
    {
        if (extra == null || extra.length == 0) return this.tags;

        String key = String.join(" ", extra);
        IntSet cached = this.valueTags.get(key);
        if (cached != null) return cached;

        IntOpenHashSet set = new IntOpenHashSet(this.tags.size() + extra.length);
        set.addAll(this.tags);
        for (String tag : extra)
        {
            // Expanded so a dotted tag is also reachable by its family prefixes.
            Tags.expandInto(set, tag);
        }
        IntSet frozen = set.isEmpty() ? IntSets.EMPTY_SET : IntSets.unmodifiable(set);
        this.valueTags.put(key, frozen);
        return frozen;
    }

    /** Registers a value for reprojection, so tag bits claimed by later abilities reach it. */
    private static Value watch(Value value)
    {
        TagBits.watch(value);
        return value;
    }

    /** Widens a table to the level cap, holding its last value. */
    private float[] expand(float[] table)
    {
        if (table.length >= this.maxLevel) return table;
        float[] out = new float[this.maxLevel];
        for (int i = 0; i < out.length; i++)
            out[i] = table[Math.min(i, table.length - 1)];
        return out;
    }

    /**
     * Compiles a formula to a linear {@link Value} ({@code base + coeff * term + …}), which is what
     * lets values bake, stage and be modified. Non-constant products become one anonymous term (see
     * {@code Parser.combine}).
     */
    private Value formula(String authored, long fieldPath, long tags, @Nullable IntSet nativeTags,
                          String fieldName, float fallback)
    {
        Sum parsed = new Parser(authored, fieldName).parse();
        if (parsed == null) return Value.constant(fallback);

        double base = parsed.base;
        int[] ids = parsed.termIds.toIntArray();
        float[] coeffs = parsed.narrowedCoefficients();
        Stage stage = AbilityVocabulary.stageOf(ids, false);

        // Detached values (bind conditions etc.) have no cast scratch; read live instead.
        if (this.binding > 0 && stage == Stage.CAST) stage = Stage.TICK;

        // Settles by level: fold to a table.
        if (stage.isBaked() && bakeable(ids))
        {
            float[] table = new float[this.maxLevel];
            for (int level = 1; level <= this.maxLevel; level++)
            {
                double total = base;
                for (int i = 0; i < ids.length; i++)
                    total += (double) coeffs[i] * atLevel(ids[i], level);
                table[level - 1] = (float) total;
            }
            return watch(Value.baked(fieldPath, tags, nativeTags, stage, table, (byte) 0, null));
        }

        // CAST-stage values resolve once per tick into the move's scratch (never a nested builder's).
        // No move builder, or a sealed one (claimCastSlot < 0), falls back to reading live.
        int slot = stage == Stage.CAST && this.moveBuilder != null ? this.moveBuilder.claimCastSlot() : -1;
        if (slot < 0 && stage == Stage.CAST) stage = Stage.TICK;
        Value value = Value.runtime(fieldPath, tags, nativeTags, stage, slot, (float) base, ids, coeffs,
            (byte) 0, null);
        if (slot >= 0) this.moveBuilder.setCastValue(slot, value);
        return watch(value);
    }

    // ======================== FORMULA PARSING ========================
    /** A parsed (sub)formula: a constant plus scaled terms. */
    private static final class Sum
    {
        private double base;
        private final IntArrayList termIds = new IntArrayList();
        /** Double while parsing, narrowed once at build, so repeated scaling does not accumulate float error. */
        private final DoubleArrayList coefficients = new DoubleArrayList();

        /** A plain number: the only thing another sum may be scaled by directly. */
        boolean isConstant() {
            return this.termIds.isEmpty();
        }

        void scale(double factor)
        {
            this.base *= factor;
            for (int i = 0; i < this.coefficients.size(); i++)
                this.coefficients.set(i, this.coefficients.getDouble(i) * factor);
        }

        void add(Sum other, double factor)
        {
            this.base += other.base * factor;
            for (int i = 0; i < other.termIds.size(); i++)
            {
                this.termIds.add(other.termIds.getInt(i));
                this.coefficients.add(other.coefficients.getDouble(i) * factor);
            }
        }

        float[] narrowedCoefficients()
        {
            float[] out = new float[this.coefficients.size()];
            for (int i = 0; i < out.length; i++)
                out[i] = (float) this.coefficients.getDouble(i);
            return out;
        }

        int[] terms() {
            return this.termIds.toIntArray();
        }
    }

    /**
     * Recursive descent over {@code sum := product (('+'|'-') product)*},
     * {@code product := unary (('*'|'/') unary)*}, {@code unary := ('-'|'+')? atom},
     * {@code atom := number | input | call | '(' sum ')'}, {@code call := name '(' sum (',' sum)* ')'}.
     *
     * <p>The result stays linear: a constant factor distributes over the other side's terms, and any
     * other product or quotient becomes one anonymous term ({@link #combine}).
     */
    private final class Parser
    {
        private final String text;
        private final String fieldName;
        private int at;
        private boolean failed;

        Parser(String text, String fieldName)
        {
            this.text = text;
            this.fieldName = fieldName;
        }

        /** The whole formula, or null having already reported why not. */
        @Nullable
        Sum parse()
        {
            Sum sum = sum();
            if (this.failed) return null;

            skipSpace();
            if (this.at < this.text.length())
            {
                fail("'" + this.text + "' has a stray '" + this.text.charAt(this.at) + "' in it");
                return null;
            }
            return sum;
        }

        @Nullable
        private Sum sum()
        {
            Sum total = product();
            if (total == null) return null;

            while (true)
            {
                skipSpace();
                char c = peek();
                if (c != '+' && c != '-') return total;

                this.at++;
                Sum next = product();
                if (next == null) return null;
                total.add(next, c == '-' ? -1.0 : 1.0);
            }
        }

        @Nullable
        private Sum product()
        {
            Sum total = unary();
            if (total == null) return null;

            while (true)
            {
                skipSpace();
                char c = peek();
                if (c != '*' && c != '/') return total;

                this.at++;
                Sum next = unary();
                if (next == null) return null;

                if (c == '/')
                {
                    if (next.isConstant())
                    {
                        if (next.base == 0.0)
                        {
                            fail("'" + this.text + "' divides by zero");
                            return null;
                        }
                        total.scale(1.0 / next.base);
                        continue;
                    }

                    Sum combined = combine(total, next, true);
                    if (combined == null) return null;
                    total = combined;
                    continue;
                }

                if (next.isConstant())
                {
                    total.scale(next.base);
                }
                else if (total.isConstant())
                {
                    double factor = total.base;
                    total = next;
                    total.scale(factor);
                }
                else
                {
                    Sum combined = combine(total, next, false);
                    if (combined == null) return null;
                    total = combined;
                }
            }
        }

        /**
         * Combines two non-constant sides into one anonymous term at coefficient one: a folded
         * per-level {@link ParamTerm} when both settle by level ({@code "@Damage * Level"}), else a
         * {@link ProductTerm} resolved live ({@code "@Damage * Stat.Strength"}).
         */
        @Nullable
        private Sum combine(Sum left, Sum right, boolean divide)
        {
            Sum out = new Sum();
            out.coefficients.add(1.0);

            if (bakeable(left) && bakeable(right))
            {
                float[] table = new float[maxLevel];
                for (int level = 1; level <= maxLevel; level++)
                {
                    double a = valueAt(left, level);
                    double b = valueAt(right, level);
                    if (divide && b == 0.0)
                    {
                        fail("'" + this.text + "' divides by zero at level " + level);
                        return null;
                    }
                    table[level - 1] = (float) (divide ? a / b : a * b);
                }
                out.termIds.add(AbilityVocabulary.registerTerm(mintedTermName(), new ParamTerm(table)));
                return out;
            }

            out.termIds.add(AbilityVocabulary.registerTerm(mintedTermName(), new ProductTerm(
                linearOf(left), linearOf(right), divide ? ProductTerm.DIVIDE : ProductTerm.MULTIPLY)));
            return out;
        }

        private ProductTerm.Linear linearOf(Sum sum) {
            return new ProductTerm.Linear((float) sum.base, sum.terms(), sum.narrowedCoefficients());
        }

        /**
         * A function call: {@code floor}, {@code ceil}, {@code round}, {@code abs}, {@code sqrt},
         * {@code min}, {@code max}, {@code pow}, {@code clamp}, {@code lerp}.
         *
         * <ul>
         * <li>{@code floor}/{@code ceil}/{@code round} are fold-only: the argument must settle by
         *     level, so a step cannot move mid-cast.</li>
         * <li>The rest fold to a per-level table when every argument settles by level, else mint a
         *     live {@link FunctionTerm}.</li>
         * </ul>
         *
         * <pre>
         * "min(Ce, @SoftCap) + max(0, Ce - @SoftCap) * @OverflowRate"
         * "1 - @MaxReduction * clamp((Ratio - @Start) / (@Full - @Start), 0, 1)"
         * </pre>
         */
        @Nullable
        private Sum call(String name)
        {
            this.at++;

            // Arguments first, so a wrong name reports itself rather than a parse failure mid-brackets.
            List<Sum> args = new ArrayList<>(3);
            while (true)
            {
                Sum arg = sum();
                if (arg == null) return null;
                args.add(arg);

                skipSpace();
                if (peek() != ',') break;
                this.at++;
            }

            if (peek() != ')')
            {
                fail("'" + this.text + "' has an unclosed '(' after " + name);
                return null;
            }
            this.at++;

            int step = switch (name)
            {
                case "floor" -> 0;
                case "ceil" -> 1;
                case "round" -> 2;
                default -> -1;
            };
            byte op = step < 0 ? FunctionTerm.opOf(name) : -1;

            if (step < 0 && op < 0)
            {
                fail("'" + name + "' is not a function — floor, ceil, round, abs, sqrt, min, max,"
                    + " pow, clamp and lerp are the ones there are. Anything else is an input, and an"
                    + " input takes no brackets");
                return null;
            }

            int wanted = step >= 0 ? 1 : FunctionTerm.arityOf(op);
            if (args.size() != wanted)
            {
                fail("'" + this.text + "': " + name + " takes " + wanted
                    + (wanted == 1 ? " argument, not " : " arguments, not ") + args.size());
                return null;
            }

            boolean foldable = true;
            for (Sum arg : args) foldable &= bakeable(arg);

            if (step >= 0 && !foldable)
            {
                fail("'" + this.text + "': " + name + " needs a number that settles by LEVEL, and this"
                    + " one is resolved per cast. A step that can move while the ability runs is not a"
                    + " step — use min, max or clamp if what you want is a bound rather than a step");
                return null;
            }

            Sum out = new Sum();
            out.coefficients.add(1.0);

            if (foldable)
            {
                double[] evaluated = new double[args.size()];
                float[] table = new float[maxLevel];
                for (int level = 1; level <= maxLevel; level++)
                {
                    for (int i = 0; i < args.size(); i++) evaluated[i] = valueAt(args.get(i), level);
                    table[level - 1] = (float) (step >= 0 ? switch (step)
                    {
                        case 0 -> Math.floor(evaluated[0]);
                        case 1 -> Math.ceil(evaluated[0]);
                        default -> Math.round(evaluated[0]);
                    } : FunctionTerm.apply(op, evaluated));
                }

                out.termIds.add(AbilityVocabulary.registerTerm(mintedTermName(), new ParamTerm(table)));
                return out;
            }

            ProductTerm.Linear[] sides = new ProductTerm.Linear[args.size()];
            for (int i = 0; i < args.size(); i++) sides[i] = linearOf(args.get(i));
            out.termIds.add(AbilityVocabulary.registerTerm(mintedTermName(), new FunctionTerm(sides, op)));
            return out;
        }

        @Nullable
        private Sum unary()
        {
            skipSpace();
            char c = peek();
            if (c == '-' || c == '+')
            {
                this.at++;
                Sum inner = unary();
                if (inner == null) return null;
                if (c == '-') inner.scale(-1.0);
                return inner;
            }
            return atom();
        }

        @Nullable
        private Sum atom()
        {
            skipSpace();
            if (this.at >= this.text.length())
            {
                fail("'" + this.text + "' ends where a number or an input was expected");
                return null;
            }

            char c = this.text.charAt(this.at);
            if (c == '(')
            {
                this.at++;
                Sum inner = sum();
                if (inner == null) return null;

                skipSpace();
                if (peek() != ')')
                {
                    fail("'" + this.text + "' has an unclosed '('");
                    return null;
                }
                this.at++;
                return inner;
            }

            if (c >= '0' && c <= '9' || c == '.') return number();
            return input();
        }

        /** A literal, scientific notation included. */
        @Nullable
        private Sum number()
        {
            int start = this.at;
            while (this.at < this.text.length())
            {
                char c = this.text.charAt(this.at);
                if (c >= '0' && c <= '9' || c == '.') this.at++;
                else if ((c == 'e' || c == 'E') && this.at > start) this.at++;
                else if ((c == '-' || c == '+') && this.at > start && isExponent(this.text.charAt(this.at - 1)))
                    this.at++;
                else break;
            }

            String token = this.text.substring(start, this.at);
            try
            {
                Sum sum = new Sum();
                sum.base = Double.parseDouble(token);
                return sum;
            }
            catch (NumberFormatException e)
            {
                fail("'" + token + "' is not a number");
                return null;
            }
        }

        private static boolean isExponent(char c) {
            return c == 'e' || c == 'E';
        }

        /** A param, charge, stat, attribute: anything the term table can bind. */
        @Nullable
        private Sum input()
        {
            int start = this.at;
            while (this.at < this.text.length())
            {
                char c = this.text.charAt(this.at);
                // '#' is part of a name ("Construct.Kin.#Red"); ConstructTerm and LevelTerm strip it.
                boolean part = c == '_' || c == '.' || c == '@' || c == '$' || c == '#'
                    || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9';
                if (!part) break;
                this.at++;
            }

            String token = this.text.substring(start, this.at);
            if (token.isEmpty())
            {
                fail("'" + this.text + "' has a stray '" + this.text.charAt(this.at) + "' in it");
                return null;
            }

            // A name followed by '(' is a call; no reserved keyword table.
            skipSpace();
            if (peek() == '(') return call(token);

            int termId = resolve(token, this.fieldName);
            if (termId < 0)
            {
                // resolve() already reported it.
                this.failed = true;
                return null;
            }

            Sum sum = new Sum();
            sum.termIds.add(termId);
            sum.coefficients.add(1.0);
            return sum;
        }

        private char peek() {
            return this.at < this.text.length() ? this.text.charAt(this.at) : '\0';
        }

        private void skipSpace()
        {
            while (this.at < this.text.length() && this.text.charAt(this.at) <= ' ')
                this.at++;
        }

        private void fail(String message)
        {
            if (!this.failed) error(this.fieldName, message);
            this.failed = true;
        }
    }

    /**
     * Resolves one authored input: {@code @Name} is a param; anything else ({@code $Charge},
     * {@code Level}, {@code Stat.Strength}) is a registered term. Unknown names are load errors.
     */
    private int resolve(String token, String fieldName)
    {
        if (token.charAt(0) == '@')
        {
            String name = token.substring(1);

            // Inside a scope, only that scope's params resolve.
            if (!this.paramScopes.isEmpty())
            {
                int bound = this.paramScopes.get(this.paramScopes.size() - 1).getInt(name);
                if (bound < 0)
                {
                    error(fieldName, "'@" + name + "' is not a param of "
                        + this.scopeLabels.get(this.scopeLabels.size() - 1));
                }
                return bound;
            }

            int termId = this.params.getInt(name);
            if (termId < 0) error(fieldName, "'@" + name + "' is not a param of this ability");
            return termId;
        }

        String name = token.charAt(0) == '$' ? token.substring(1) : token;
        int termId = AbilityVocabulary.resolveTerm(name);
        if (termId < 0) error(fieldName, "'" + token + "' is not a registered input");
        return termId;
    }

    private boolean bakeable(Sum sum) {
        return bakeable(sum.terms());
    }

    /** A sub-expression's value at a level. Only valid if {@link #bakeable(Sum)}; live terms read 0. */
    private double valueAt(Sum sum, int level)
    {
        double total = sum.base;
        int[] ids = sum.terms();
        for (int i = 0; i < ids.length; i++)
            total += sum.coefficients.getDouble(i) * atLevel(ids[i], level);
        return total;
    }

    /** Deterministic name for a minted term, so a reload replaces entries (keeping ids) instead of growing. */
    private String mintedTermName() {
        return this.abilityId + "@@" + this.foldSeq++;
    }

    /** Whether every term can be evaluated from the level alone (the condition for folding). */
    private boolean bakeable(int[] termIds)
    {
        for (int termId : termIds)
        {
            if (termId == this.levelTermId) continue;
            if (!(AbilityVocabulary.term(termId) instanceof ParamTerm)) return false;
        }
        return true;
    }

    private float atLevel(int termId, int level)
    {
        if (termId == this.levelTermId) return level;
        return AbilityVocabulary.term(termId) instanceof ParamTerm param ? param.at(level) : 0.0f;
    }

    // ======================== PREDICATES ========================
    /**
     * Parses {@code "<value> <op> <value>"}, or a bare value read as truthiness.
     *
     * <pre>
     * "$Charge >= @MinTier"     a comparison
     * "Marker.Cursed"           the same as "Marker.Cursed > 0"
     * "!Marker.Cursed"          the same as "Marker.Cursed <= 0"
     * </pre>
     *
     * <p>Both sides are ordinary values; the value layer has no boolean form.
     */
    @Override
    public Predicate predicate(@Nullable BsonValue authored, String fieldName)
    {
        if (authored == null || authored.isNull()) return Predicate.always();
        if (!authored.isString())
        {
            error(fieldName, "a condition is a string, like \"$Charge >= 2\"");
            return Predicate.always();
        }

        String text = authored.asString().getValue();
        int at = -1;
        int length = 0;
        for (String symbol : new String[] { ">=", "<=", "==", "!=", "=>", "=<", "<>", ">", "<", "=" })
        {
            int found = text.indexOf(symbol);
            if (found < 0) continue;
            if (at < 0 || found < at || (found == at && symbol.length() > length))
            {
                at = found;
                length = symbol.length();
            }
        }
        // No comparison: desugar to truthiness.
        if (at < 0)
        {
            boolean negated = text.startsWith("!");
            String term = (negated ? text.substring(1) : text).trim();
            if (term.isEmpty())
            {
                error(fieldName, "'" + text + "' names nothing to test");
                return Predicate.always();
            }
            Value value = value(new org.bson.BsonString(term), fieldName, 0.0f);
            return negated ? new Predicate(value, Predicate.LE, Value.constant(0.0f))
                           : new Predicate(value, Predicate.GT, Value.constant(0.0f));
        }

        byte op = Predicate.op(text.substring(at, at + length));
        if (op == Predicate.UNKNOWN_OP)
        {
            error(fieldName, "'" + text.substring(at, at + length) + "' is not a comparison");
            return Predicate.always();
        }

        Value left = value(new org.bson.BsonString(text.substring(0, at).trim()), fieldName, 0.0f);
        Value right = value(new org.bson.BsonString(text.substring(at + length).trim()), fieldName, 0.0f);
        return new Predicate(left, op, right);
    }

    // ======================== DIAGNOSTICS ========================
    @Override
    public void push(String segment)
    {
        this.pathMarks.add(this.path.length());
        if (this.path.length() > 0) this.path.append('/');
        this.path.append(segment);
    }

    @Override
    public void pop()
    {
        if (this.pathMarks.isEmpty()) return;
        this.path.setLength(this.pathMarks.removeInt(this.pathMarks.size() - 1));
    }

    @Override
    public void error(String message) {
        this.errors.add(this.path + ": " + message);
    }

    @Override
    public void error(String field, String message) {
        this.errors.add(this.path + "/" + field + ": " + message);
    }

    /**
     * A move's declaration index, from the published table. Abilities compiled before their target
     * miss; the recompile after a full asset load resolves them.
     */
    @Override
    public int moveIndex(String abilityId, String moveName)
    {
        ProgramRegistry.Compiled compiled = ProgramRegistry.of(abilityId);
        return compiled != null ? compiled.indexOf(moveName) : -1;
    }
}
