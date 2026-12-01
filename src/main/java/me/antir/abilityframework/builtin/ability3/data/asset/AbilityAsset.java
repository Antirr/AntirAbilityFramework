package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.codec.AssetCodecMapCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.data.Tags;
import javax.annotation.Nullable;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.CodecResolvers.ParamValue;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.core.triggers.Trigger;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One JSON file per ability (design doc 4.2). Id from the file name, case-insensitive,
 * hot reload + "Parent" inheritance via the engine asset store. The asset is pure
 * decoded data; the compiler links and flattens it into an AbilityProgram. The indexed
 * asset map interns ability ids to stable ints (replication/AbilitySlots use later).
 *
 * <p>Abilities can also be authored in code: {@code AbilityAsset.code("my_ability")
 * .withMaxLevel(3).withExecute(...)} then registered via
 * {@code AbilityApi.registerCodeAbility(asset)}.
 */
public class AbilityAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, AbilityAsset>>
{
    public enum Activation
    {
        Active,
        Passive;

        public static final EnumCodec<Activation> CODEC = new EnumCodec<>(Activation.class);
    }

    /**
     * Shared field definitions with NO supplier — the reusable parent for subtypes. A subclass
     * builds its own codec via {@code BuilderCodec.builder(Sub.class, Sub::new, ABSTRACT_CODEC)}
     * (or {@code abstractBuilder(Sub.class, ABSTRACT_CODEC)} if it will itself be subclassed),
     * inheriting every base key without re-declaring it (the engine's Interaction pattern).
     */
    public static final BuilderCodec<AbilityAsset> ABSTRACT_CODEC;
    /** Concrete codec for the base "Ability" type: {@link AbilityAsset}'s supplier + {@link #ABSTRACT_CODEC}. */
    public static final BuilderCodec<AbilityAsset> CODEC;

    /** Store codec: dispatches on "Type" (defaulting to Ability) and owns id/data wiring. */
    public static final AssetCodecMapCodec<String, AbilityAsset> MAP_CODEC = new AssetCodecMapCodec<>(Codec.STRING,
        (a, v) -> a.id = v, a -> a.id,
        (a, v) -> a.data = v, a -> a.data, true);

    private String id;
    private AssetExtraInfo.Data data;
    private boolean abstractTemplate;
    private String displayName = "";
    private String description = "";
    private String icon = "";
    private int maxLevel = 1;
    private Map<String, ParamValue> params = Map.of();
    private CooldownDef cooldown;
    private ChargeBankDef chargeBank;
    private UnlockRequirement[] unlock = UnlockRequirement.EMPTY;
    private ActionList onStart = ActionList.EMPTY;
    private ActionList onExecute = ActionList.EMPTY;
    private ActionList onFail = ActionList.EMPTY;
    /** The legacy one-list form; normalized into the pair above by the compiler, then empty. */
    private ActionList legacyExecute;
    // Flat timeline keys (action-only gate design): wind-up and recovery are plain numbers;
    // channel/charge are root Channeled/Chargeable actions in OnStart.
    private ScaledFloat windupSeconds;
    private boolean windupInterruptible = true;
    private ActionList onWindupStart = ActionList.EMPTY;
    private ScaledFloat recoverySeconds;
    private BufferDef buffer;
    // Lifecycle hooks: run once when the ability enters/leaves a book, never on a cast.
    private ActionList onLearn = ActionList.EMPTY;
    private ActionList onUnlearn = ActionList.EMPTY;
    private String barrierId = "";
    private Activation activation = Activation.Active;
    private Trigger[] triggers = new Trigger[0];
    private Map<String, StateDef> states = Map.of();
    private Map<String, MoveDef> moves = Map.of();
    private ComboDef combo;
    private AIHintsDef aiHints;
    private LevelingDef leveling;
    private String iconPath = "Icons/Abilities/";
    // Concurrency declaration for the ability's own timeline (moves-runners-dispatch
    // design 5): interned onto the synthetic timeline move(s) at compile.
    private String lane = "";
    private String band = "";
    private String lanePolicy = "";

    /** The indexed map of all loaded ability assets (string id -> interned index). */
    public static IndexedLookupTableAssetMap<String, AbilityAsset> getAssetMap() {
        return AbilitiesModule.getAbilityAssetMap();
    }

    /** Template-only asset (see "Abstract"): a Parent for other abilities, never compiled. */
    public boolean isAbstract() {
        return abstractTemplate;
    }

    @Override
    public String getId() {
        return id;
    }

    public AssetExtraInfo.Data getData() {
        return this.data;
    }

    /** Authored UI name, or the id when none is set. */
    public String getDisplayName() {
        return !displayName.isEmpty() ? displayName : id;
    }

    public String getDescription() {
        return description;
    }

    /**
     * The UI texture path for this ability. With no authored {@code Icon} it is the folder plus the
     * asset id ({@code "Icons/Abilities/Pull_Orb.png"}), so the common case stays convention-driven
     * and no JSON has to name its own file. An authored {@code Icon} is a bare FILE NAME resolved
     * against that same folder ({@code "Blue_Alt"} → {@code "Icons/Abilities/Blue_Alt.png"}) — UNLESS
     * it is path-qualified (contains a {@code '/'}), in which case it replaces the whole path verbatim:
     * the escape hatch for the one ability whose art lives outside the folder. The {@code ".png"}
     * suffix is optional in both forms. Set {@code IconPath} to move a whole family's folder without
     * naming every file.
     */
    public String getIcon()
    {
        if (icon.isEmpty()) return iconPath + id + ".png";
        String file = icon.endsWith(".png") ? icon : icon + ".png";
        return file.indexOf('/') >= 0 ? file : iconPath + file;
    }

    public void setIconPath(String iconPath)
    {
        this.iconPath = normalizeFolder(iconPath);
    }

    /** A folder always ends in {@code '/'} so it concatenates cleanly with a bare file name. */
    private static String normalizeFolder(String path)
    {
        if (path == null || path.isEmpty()) return "";
        return path.endsWith("/") ? path : path + "/";
    }

    public int getMaxLevel() {
        return Math.max(1, maxLevel);
    }

    // ---- code authoring API ------------------------------------------------------
    /** No-arg: used by the engine asset pipeline (JSON decode) and by {@link #code(String)}. */
    public AbilityAsset() {}

    /**
     * Code-authoring constructor for {@code extends AbilityAsset} subclasses: sets the id and mints
     * the asset {@link AssetExtraInfo.Data} (so getData()/tags()/withTags behave like a JSON asset —
     * never null), exactly like {@link #code(String)} does for the fluent path. A code subclass
     * calls {@code super(id)} and then configures itself in its constructor via the {@code with*}
     * setters (each mutates {@code this} and is safe to chain):
     * <pre>
     * public final class FireballAbility extends AbilityAsset {
     *     public FireballAbility() {
     *         super("fireball");
     *         withMaxLevel(3)
     *             .withCooldown(ScaledFloat.of(4f), 1)
     *             .withExecute(new DealDamageAction(ScaledFloat.of(6f), "Fire"));
     *     }
     * }
     * AbilityApi.registerCodeAbility(new FireballAbility());
     * </pre>
     * The Data is stamped with {@code getClass()} so a subclass registers under its own type.
     */
    protected AbilityAsset(String id, String... tags)
    {
        this.id = id;
        this.data = new AssetExtraInfo.Data(getClass(), id, null);
        putFlatTags(tags);
    }

    /** Starts a code-defined ability (no JSON file), fluent-builder style. Register via AbilityApi. */
    public static AbilityAsset code(String id)
    {
        // JSON assets get their Data from the engine asset pipeline; code assets mint their own
        // so getData()/tags()/withTags behave identically on both paths (never a null data).
        return new AbilityAsset(id);
    }

    /** Inert replacement installed when an ability file is removed (indexed slots persist). */
    public static AbilityAsset getUnknownFor(String id) {
        return code(id);
    }

    public AbilityAsset withMaxLevel(int maxLevel)
    {
        this.maxLevel = maxLevel;
        return this;
    }

    // ---- code-subclass assembly hooks (populate outside the constructor) ----------

    private transient boolean assembled;

    /**
     * One-shot assembly for {@code extends AbilityAsset} subclasses: invoked exactly once by
     * {@link AbilityApi#registerCodeAbility} (through
     * {@link AbilityDefinitions}) BEFORE the first compile,
     * so a subclass can populate itself in overridable hooks instead of cramming the constructor.
     * No-op for fluent {@link #code} assets and JSON assets (they override nothing).
     */
    public final void assembleCodeAbility()
    {
        if (assembled) return;
        assembled = true;
        defineActions();
        defineMoves();
        defineStates();
        define();
    }

    /** Override to build the execute action list (use {@link #addActions} / {@link #withExecute}). */
    protected void defineActions() {}

    /** Override to register moves (use {@link #addMove}). */
    protected void defineMoves() {}

    /** Override to register states (use {@link #addState}). */
    protected void defineStates() {}

    /** Override for any remaining configuration (cooldown, triggers, windup/recovery, …). */
    protected void define() {}

    // ---- additive setters (extend rather than replace) ----------------------------

    /** Appends actions to the legacy execute list ({@link #withExecute} replaces it instead). */
    public AbilityAsset addActions(Action... actions)
    {
        if (actions == null || actions.length == 0) return this;
        Action[] existing = legacyExecute != null ? legacyExecute.actions() : new Action[0];
        this.legacyExecute = ActionList.of(append(existing, actions));
        return this;
    }

    /** Adds one move (additive — same map JSON "Moves" fills). */
    public AbilityAsset addMove(String name, MoveDef move) {
        return withMove(name, move);
    }

    /** Fluent factory for a move on a given slot: {@code addMove("Warp", move("Primary").cooldown(3f)…)}. */
    protected MoveDef move(String slot) {
        return new MoveDef(slot);
    }

    /** Adds one state (additive — same map JSON "States" fills). */
    public AbilityAsset addState(String name, StateDef state) {
        return withState(name, state);
    }

    /** Appends passive triggers ({@link #withTriggers} replaces instead). */
    public AbilityAsset addTriggers(Trigger... triggers)
    {
        this.triggers = append(this.triggers, triggers);
        return this;
    }

    private static <T> T[] append(T[] base, T[] extra)
    {
        if (extra == null || extra.length == 0) return base;
        T[] merged = java.util.Arrays.copyOf(base, base.length + extra.length);
        System.arraycopy(extra, 0, merged, base.length, extra.length);
        return merged;
    }

    private static final String[] NO_VALUES = new String[0];

    /**
     * Code-ability category tags. Each tag is interned VERBATIM into the engine's global
     * tag table (the SAME table JSON "Tags" feeds, via {@link AssetExtraInfo.Data#putTags}),
     * stored as a bare key with no values so it stays FLAT — a plain {@code "Ratio"}, never a
     * {@code "Category=Ratio"} composite. JSON abilities author the native "Tags" key instead;
     * both land in {@link #getData()} and are read back through {@link #tagSet()}.
     */
    public AbilityAsset withTags(String... tags)
    {
        putFlatTags(tags);
        return this;
    }

    /**
     * Adds one CATEGORIZED tag group, additive — the code equivalent of a JSON
     * {@code "Tags": { "Category": ["Ratio", "Buff"] }} entry. Interns (into the same global table)
     * the category key, each value, AND each {@code "Category=value"} composite, so a filter can
     * match on the bare value ({@code "Ratio"}) or the qualified pair ({@code "Category=Ratio"}).
     * Repeated calls merge (engine {@code putTags} combines), so build up
     * {@code {Category:[…], Output:[…]}} one group per call.
     */
    public AbilityAsset addTag(String category, String... values)
    {
        if (category == null) return this;
        ensureData();
        this.data.putTags(Map.of(category, values != null ? values : NO_VALUES));
        return this;
    }

    /**
     * Bulk categorized tags in the exact JSON {@code "Tags"} shape:
     * {@code addTags(Map.of("Category", new String[]{"Ratio"}, "Output", new String[]{"Damage"}))}.
     * Additive (merges with any tags already present).
     */
    public AbilityAsset addTags(Map<String, String[]> tags)
    {
        if (tags == null || tags.isEmpty()) return this;
        ensureData();
        this.data.putTags(tags);
        return this;
    }

    private transient String currentTagCategory;

    /**
     * Opens a tag CATEGORY and makes it the target of following {@link #addChild} calls — the fluent
     * form of {@code "Tags": { "Category": ["Ratio", "Buff"] }}:
     * <pre>addTag("Category").addChild("Ratio").addChild("Buff").addTag("Output").addChild("Damage")</pre>
     * (More specific than {@link #addTag(String, String...)}, so a one-arg call binds here.) The bare
     * category key is interned immediately; each {@link #addChild} merges one value under it.
     */
    public AbilityAsset addTag(String category)
    {
        if (category == null) return this;
        ensureData();
        this.currentTagCategory = category;
        this.data.putTags(Map.of(category, NO_VALUES));
        return this;
    }

    /** Adds one value under the category last opened by {@link #addTag(String)}. No-op if none is open. */
    public AbilityAsset addChild(String value)
    {
        if (currentTagCategory == null || value == null) return this;
        this.data.putTags(Map.of(currentTagCategory, new String[]{value}));
        return this;
    }

    /** Folds bare (valueless) tag spellings into the asset Data; shared by the ctor and {@link #withTags(String...)}. */
    private void putFlatTags(String... tags)
    {
        if (tags == null || tags.length == 0) return;
        ensureData();
        Map<String, String[]> flat = new HashMap<>(tags.length);
        for (String tag : tags)
            flat.put(tag, NO_VALUES);

        this.data.putTags(flat);
    }

    private void ensureData()
    {
        if (this.data == null) this.data = new AssetExtraInfo.Data(getClass(), id, null);
    }

    /**
     * The ability's category tags as the engine's native interned set — a live view of the asset
     * data's expanded indexes (keys, values, AND any "key=value" composites are all flattened in,
     * so a plain value tag is directly queryable). Empty when the ability has no tags. The compiler
     * stores this on the program; authored filters ({@link Tags}) test membership against it.
     */
    public IntSet tagSet()
    {
        return data == null ? IntSets.EMPTY_SET : data.getExpandedTagIndexes();
    }

    /**
     * The native interned tag set of an ability resolved from its asset id — for damage-pipeline
     * systems that only hold an {@code AbilitySource.getAbilityId()} (the source already carries
     * the firing ability's identity; tags derive from it). Empty when unknown or untagged.
     */
    public static IntSet tagSetOf(@Nullable String abilityId)
    {
        if (abilityId == null) return IntSets.EMPTY_SET;
        AbilityAsset asset = getAssetMap().getAsset(abilityId);
        return asset != null ? asset.tagSet() : IntSets.EMPTY_SET;
    }

    /** Whether this ability carries the given interned tag index (any tag/value/composite). */
    public boolean hasTag(int tagIndex) {
        return data != null && data.getExpandedTagIndexes().contains(tagIndex);
    }

    /**
     * Whether this ability carries the given tag spelling. Looks the spelling up WITHOUT minting
     * it: an unminted tag is one no asset declares, so it could not have matched, and minting
     * would take the engine's global tag write lock on a query path.
     */
    public boolean hasTag(String tag) {
        return hasTag(Tags.indexOf(tag));
    }

    /**
     * Params are the ONE field a child merges over its Parent instead of replacing — the
     * engine runs {@code inherit(parent)} (which copies the parent's params) BEFORE applying
     * the child's JSON keys, so at this setter {@code inherited} already holds the parent's.
     * A child therefore declares only the params it changes; the rest fall through.
     */
    private static Map<String, ParamValue> mergeParams(Map<String, ParamValue> inherited, Map<String, ParamValue> child)
    {
        if (inherited == null || inherited.isEmpty()) return child;
        LinkedHashMap<String, ParamValue> merged = new LinkedHashMap<>(inherited);
        merged.putAll(child);
        return merged;
    }

    public AbilityAsset withParam(String name, ScaledFloat value)
    {
        if (!(params instanceof LinkedHashMap)) params = new LinkedHashMap<>(params);
        params.put(name, ParamValue.ofNumeric(value));
        return this;
    }

    public AbilityAsset withParam(String name, String value)
    {
        if (!(params instanceof LinkedHashMap)) params = new LinkedHashMap<>(params);
        params.put(name, ParamValue.ofString(value));
        return this;
    }

    public AbilityAsset withCooldown(ScaledFloat seconds, int charges)
    {
        this.cooldown = new CooldownDef(seconds, charges);
        return this;
    }

    /** LEGACY code-authoring: one list the compiler splits. Prefer {@link #withOnStart}/{@link #withOnExecute}. */
    public AbilityAsset withExecute(Action... actions)
    {
        this.legacyExecute = ActionList.of(actions);
        return this;
    }

    /** Replaces the legacy execute list wholesale — accepts a still-PENDING list (modifier surgery). */
    public AbilityAsset withExecute(ActionList list)
    {
        this.legacyExecute = list != null ? list : ActionList.EMPTY;
        return this;
    }

    /** The gate: pure guards and cost checks, plus any root Chargeable/Channeled marker. */
    public AbilityAsset withOnStart(Action... actions)
    {
        this.onStart = ActionList.of(actions);
        return this;
    }

    /** Replaces the gate wholesale — accepts a still-PENDING list (modifier surgery). */
    public AbilityAsset withOnStart(ActionList list)
    {
        this.onStart = list != null ? list : ActionList.EMPTY;
        return this;
    }

    public AbilityAsset withOnExecute(Action... actions)
    {
        this.onExecute = ActionList.of(actions);
        return this;
    }

    /** Replaces the payload wholesale — accepts a still-PENDING list (modifier surgery). */
    public AbilityAsset withOnExecute(ActionList list)
    {
        this.onExecute = list != null ? list : ActionList.EMPTY;
        return this;
    }

    public AbilityAsset withOnFail(ActionList list)
    {
        this.onFail = list != null ? list : ActionList.EMPTY;
        return this;
    }

    /** Flat pre-payload wind-up (the old Phases.Cast). */
    public AbilityAsset withWindup(ScaledFloat seconds)
    {
        this.windupSeconds = seconds;
        return this;
    }

    public AbilityAsset withWindupInterruptible(boolean interruptible)
    {
        this.windupInterruptible = interruptible;
        return this;
    }

    public AbilityAsset withOnWindupStart(Action... actions)
    {
        this.onWindupStart = ActionList.of(actions);
        return this;
    }

    /** Flat post-cast recovery lockout (the old Phases.Recovery). */
    public AbilityAsset withRecovery(ScaledFloat durationSeconds)
    {
        this.recoverySeconds = durationSeconds;
        return this;
    }

    /** Actions run on the learner right after this ability enters their book. @see #onLearn() */
    public AbilityAsset withOnLearn(Action... actions)
    {
        this.onLearn = ActionList.of(actions);
        return this;
    }

    /** Actions run on the learner just before this ability leaves their book. @see #onUnlearn() */
    public AbilityAsset withOnUnlearn(Action... actions)
    {
        this.onUnlearn = ActionList.of(actions);
        return this;
    }

    public AbilityAsset asPassive(Trigger... triggers)
    {
        this.activation = Activation.Passive;
        this.triggers = triggers;
        return this;
    }

    public AbilityAsset withTriggers(Trigger... triggers)
    {
        this.triggers = triggers;
        return this;
    }

    public AbilityAsset withState(String name, StateDef state)
    {
        if (!(states instanceof LinkedHashMap)) states = new LinkedHashMap<>(states);
        states.put(name, state);
        return this;
    }

    public Map<String, ParamValue> params() {
        return params;
    }

    public CooldownDef cooldown() {
        return cooldown;
    }

    public ChargeBankDef chargeBank() {
        return chargeBank;
    }

    public ScaledFloat windupSeconds() {
        return windupSeconds;
    }

    public boolean windupInterruptible() {
        return windupInterruptible;
    }

    public ActionList onWindupStart() {
        return onWindupStart;
    }

    /** ModifierMutator seam: talents inject telegraph actions into the wind-up on a CLONED asset. */
    public void setOnWindupStart(ActionList list) {
        this.onWindupStart = list != null ? list : ActionList.EMPTY;
    }

    public ScaledFloat recoverySeconds() {
        return recoverySeconds;
    }

    public BufferDef buffer() {
        return buffer;
    }

    /**
     * Actions run on the learner immediately AFTER this ability is added to their book —
     * the setup half of the learn/unlearn pair (a welcome message, a granted passive stat,
     * seeding AbilityData the ability's own program will read). Runs whether or not the
     * ability's {@code Unlock} gate is currently met: it hooks entering the BOOK, not
     * becoming castable.
     */
    public ActionList onLearn() {
        return onLearn;
    }

    /**
     * Actions run on the learner just BEFORE this ability is removed from their book — the
     * teardown half, while the slot (and so its level and state) still exists. Anything the
     * ability published onto stats is already reclaimed for free by the unlearn path; this is
     * for what it cannot know about (a construct to despawn, a flag to clear).
     */
    public ActionList onUnlearn() {
        return onUnlearn;
    }

    public UnlockRequirement[] unlock() {
        return unlock;
    }

    public AbilityAsset withUnlock(UnlockRequirement... unlock)
    {
        this.unlock = unlock;
        return this;
    }

    public String barrierId() {
        return barrierId;
    }

    public Activation activation() {
        return activation;
    }

    public Trigger[] triggers() {
        return triggers;
    }

    public Map<String, StateDef> states() {
        return states;
    }

    public Map<String, MoveDef> moves() {
        return moves;
    }

    public AbilityAsset withMove(String name, MoveDef move)
    {
        if (!(moves instanceof LinkedHashMap)) moves = new LinkedHashMap<>(moves);
        moves.put(name, move);
        return this;
    }

    /**
     * Inserts a move at the FRONT of the declaration order — which is the order bind dispatch
     * walks, so this is how a variant-gated move is placed ahead of the unguarded fallback it
     * specialises. Used by talent {@code AddMoves} injection; an appended variant move could
     * never win against a base move already sitting on the same bind.
     */
    public AbilityAsset withMoveFirst(String name, MoveDef move)
    {
        Map<String, MoveDef> reordered = new LinkedHashMap<>(moves.size() + 1);
        reordered.put(name, move);
        for (Map.Entry<String, MoveDef> existing : moves.entrySet())
            if (!existing.getKey().equals(name)) reordered.put(existing.getKey(), existing.getValue());

        moves = reordered;
        return this;
    }

    /**
     * NOTE for state-scoped injection: there is no state-specific variant of this. A talent that
     * wants its move in one stance injects it here as normal and the move names the stance itself
     * ({@code MoveDef "States"}), so injection has exactly one code path regardless of scope.
     */

    public String lane() {
        return lane;
    }

    public String band() {
        return band;
    }

    public String lanePolicy() {
        return lanePolicy;
    }

    public AbilityAsset withLane(String lane, String band)
    {
        this.lane = lane != null ? lane : "";
        this.band = band != null ? band : "";
        return this;
    }

    public ComboDef combo() {
        return combo;
    }

    public AbilityAsset withCombo(ComboDef combo)
    {
        this.combo = combo;
        return this;
    }

    public AIHintsDef aiHints() {
        return aiHints;
    }

    public LevelingDef leveling() {
        return leveling;
    }

    public AbilityAsset withLeveling(LevelingDef leveling)
    {
        this.leveling = leveling;
        return this;
    }

    public AbilityAsset withAiHints(AIHintsDef aiHints)
    {
        this.aiHints = aiHints;
        return this;
    }

    /**
     * The codec for THIS asset's concrete type. The base returns {@link #CODEC}; a
     * subclass overrides it to return its own codec so {@link #cloneViaCodec()} round-trips
     * through the right fields and preserves the subclass type. This is what lets plugins
     * subclass {@code AbilityAsset} and register a new "Type" into the shared map (the
     * Interaction-style seam) without a new asset store.
     */
    protected BuilderCodec<? extends AbilityAsset> selfCodec() {
        return CODEC;
    }

    /** The authored gate, never null. */
    public ActionList effectiveOnStart()
    {
        return onStart != null ? onStart : ActionList.EMPTY;
    }

    /** The authored payload, never null. */
    public ActionList effectiveOnExecute()
    {
        return onExecute != null ? onExecute : ActionList.EMPTY;
    }

    /** The ability-level failure handler, never null. */
    public ActionList onFail()
    {
        return onFail != null ? onFail : ActionList.EMPTY;
    }

    /** True when the ability authors no program body at all (no gate, no payload, no legacy list). */
    public boolean isBodyEmpty() {
        return effectiveOnStart().isEmpty() && effectiveOnExecute().isEmpty() && legacyExecute().isEmpty();
    }

    /** The legacy one-list body, or empty once normalized. */
    public ActionList legacyExecute()
    {
        return legacyExecute != null ? legacyExecute : ActionList.EMPTY;
    }

    /** Compiler: installs the normalized (gate, payload) pair and retires the legacy list. */
    public void setBody(ActionList onStart, ActionList onExecute)
    {
        this.onStart = onStart != null ? onStart : ActionList.EMPTY;
        this.onExecute = onExecute != null ? onExecute : ActionList.EMPTY;
        this.legacyExecute = ActionList.EMPTY;
    }

    /**
     * The "Parent" copy step: every authorable field is taken from a DEEP CLONE of the
     * parent (codec round-trip), so the child never aliases the parent's decoded
     * objects. Id/data/Abstract stay the child's own.
     *
     * <p>Overridable (and reached virtually through the MaxLevel {@code appendInherited}
     * hook) so a subclass can copy its own added fields after the base ones — call
     * {@code super.inheritFrom(parent)} then copy. See {@link #selfCodec()} for why the
     * clone preserves the subclass type.
     */
    protected void inheritFrom(AbilityAsset parent)
    {
        AbilityAsset copy = parent.cloneViaCodec();
        displayName = copy.displayName;
        description = copy.description;
        icon = copy.icon;
        iconPath = copy.iconPath;
        // NOT data: the child keeps its OWN AssetExtraInfo.Data (the engine set it before inherit).
        // NOT tags either: the engine's native "Tags" appendInherited hook (AssetBuilderCodec) runs
        // AFTER this hook and putTags the parent's raw tags into the child itself. putTags merges
        // rawTags value arrays by CONCATENATION (no dedup), so copying tags here too duplicated
        // every inherited value in getRawTags() (double menu pills; the interned tag set dedupes,
        // which is why hasTag never showed it). Parent->child tags are the engine's job alone.
        maxLevel = copy.maxLevel;
        params = copy.params;
        cooldown = copy.cooldown;
        chargeBank = copy.chargeBank;
        unlock = copy.unlock;
        onStart = copy.onStart;
        onExecute = copy.onExecute;
        onFail = copy.onFail;
        legacyExecute = copy.legacyExecute;
        windupSeconds = copy.windupSeconds;
        windupInterruptible = copy.windupInterruptible;
        onWindupStart = copy.onWindupStart;
        recoverySeconds = copy.recoverySeconds;
        buffer = copy.buffer;
        onLearn = copy.onLearn;
        onUnlearn = copy.onUnlearn;
        barrierId = copy.barrierId;
        activation = copy.activation;
        triggers = copy.triggers;
        states = copy.states;
        moves = copy.moves;
        combo = copy.combo;
        aiHints = copy.aiHints;
        leveling = copy.leveling;
        lane = copy.lane;
        band = copy.band;
        lanePolicy = copy.lanePolicy;
    }

    /**
     * Deep copy via codec round-trip. Compiled programs alias the decoded objects, so
     * modifier variants (design doc 4.5) compile against a clone, never the original.
     * Routes through {@link #selfCodec()} so a subclass clones as its own type (its extra
     * fields survive), not as a plain {@code AbilityAsset}.
     */
    public AbilityAsset cloneViaCodec()
    {
        ExtraInfo extra = ExtraInfo.THREAD_LOCAL.get();
        @SuppressWarnings("unchecked")
        BuilderCodec<AbilityAsset> codec = (BuilderCodec<AbilityAsset>) selfCodec();
        AbilityAsset copy = codec.decode(codec.encode(this, extra), extra);
        copy.id = id;
        copy.data = data;
        return copy;
    }

    static
    {
        ABSTRACT_CODEC = BuilderCodec.abstractBuilder(AbilityAsset.class)
                // The engine's "Parent" inheritance only copies fields registered through
                // appendInherited. ONE hook copies the WHOLE asset from a deep clone of the
                // parent (compiled programs alias decoded objects — sharing ActionLists between
                // parent and child would corrupt their compiled pc/len). Child JSON keys then
                // overwrite whole fields; nested structures replace wholesale, they don't merge.
                .appendInherited(new KeyedCodec<>("MaxLevel", Codec.INTEGER), (a, v) -> a.maxLevel = v, a -> a.maxLevel, (child, parent) -> child.inheritFrom(parent)).add()
                .append(new KeyedCodec<>("Abstract", Codec.BOOLEAN), (a, v) -> a.abstractTemplate = v, a -> a.abstractTemplate)
                .documentation("Template-only asset: exists to be a Parent, never compiles, can't be learned or cast. Not inherited.").add()
                .append(new KeyedCodec<>("DisplayName", Codec.STRING), (a, v) -> a.displayName = v != null ? v : "", a -> a.displayName)
                .documentation("Human-readable name for UI; falls back to the id when empty.").add()
                .append(new KeyedCodec<>("Description", Codec.STRING), (a, v) -> a.description = v != null ? v : "", a -> a.description)
                .documentation("Short UI description for this ability.").add()
                .append(new KeyedCodec<>("Icon", Codec.STRING), (a, v) -> a.icon = v != null ? v : "", a -> a.icon)
                .documentation("Icon for UI display. Omit to use the convention IconPath + <asset id> + \".png\". "
                        + "A bare FILE NAME (\"Blue_Alt\") resolves against IconPath; a PATH-QUALIFIED value "
                        + "(anything containing '/') replaces the whole path verbatim. \".png\" is optional in both forms.").add()
                .append(new KeyedCodec<>("IconPath", Codec.STRING), (a, v) -> a.setIconPath(v != null ? v : ""), a -> a.iconPath)
                .documentation("Folder that Icon (or the asset id) resolves against; default \"Icons/Abilities/\". "
                        + "A trailing '/' is added when missing. Ignored when Icon is path-qualified.").add()
                .append(new KeyedCodec<>("Params", new MapCodec<>(ParamValue.CODEC, LinkedHashMap::new)), (a, v) -> a.params = mergeParams(a.params, v), a -> a.params)
                .documentation("Named values referenced anywhere as \"@Name\". A number/array/formula resolves "
                        + "numerically; a literal string resolves as text or an asset id (e.g. an animation or sound). "
                        + "UNLIKE other fields, a child's Params MERGE over the Parent's by key (override only what differs).").add()
                .append(new KeyedCodec<>("Cooldown", CooldownDef.CODEC), (a, v) -> a.cooldown = v, a -> a.cooldown).add()
                .append(new KeyedCodec<>("ChargeBank", ChargeBankDef.CODEC), (a, v) -> a.chargeBank = v, a -> a.chargeBank)
                .documentation("Native persisted \"combo\" charge (single shared value): a BankCharge move fills it, a "
                        + "UseChargeBank move + SpendChargeBank action spends it. Tunes cap + idle decay.").add()
                .append(new KeyedCodec<>("Unlock", new ArrayCodec<>(AbilityRegistries.UNLOCK_REQUIREMENTS, UnlockRequirement[]::new)), (a, v) -> a.unlock = v, a -> a.unlock)
                .documentation("One-shot requirements to UNLOCK this ability (its default state): met-once → permanently slottable/usable. The unlock layer writes a flag on AbilityStates; NOT a cast-time check.").add()
                .append(new KeyedCodec<>("OnStart", ActionList.CODEC), (a, v) -> a.onStart = v, a -> a.onStart)
                .documentation("The GATE: pure guards and IAbilityCost checks, run at activation before any charge spend, "
                        + "cooldown arming or windup. Every action here must be side-effect-free (compile-enforced). A root "
                        + "Chargeable/Channeled marker goes at the END of this list. An abort here runs OnFail.").add()
                .append(new KeyedCodec<>("OnExecute", ActionList.CODEC), (a, v) -> a.onExecute = v, a -> a.onExecute)
                .documentation("The PAYLOAD: runs when OnStart completes without aborting.").add()
                .append(new KeyedCodec<>("OnFail", ActionList.CODEC), (a, v) -> a.onFail = v, a -> a.onFail)
                .documentation("Failure handler for the ability's own program (the same key a Move carries): runs when an "
                        + "OnStart guard aborts. Nothing after the failure point — cost, cooldown, payload — runs.").add()
                .append(new KeyedCodec<>("Execute", ActionList.CODEC), (a, v) -> a.legacyExecute = v, a -> a.legacyExecute)
                .documentation("LEGACY, being migrated out: one list whose gate/payload boundary the compiler INFERS (the "
                        + "first root Chargeable/Channeled, else the end of the leading pure run). Author OnStart/OnExecute "
                        + "instead — this key is normalized into that pair at compile and will be deleted.").add()
                .append(new KeyedCodec<>("WindupSeconds", ScaledFloat.CODEC), (a, v) -> a.windupSeconds = v, a -> a.windupSeconds)
                .documentation("Pre-payload wind-up in seconds (0 = none); the payload runs when it completes.").add()
                .append(new KeyedCodec<>("WindupInterruptible", Codec.BOOLEAN), (a, v) -> a.windupInterruptible = v, a -> a.windupInterruptible)
                .documentation("Whether damage interrupts the wind-up (default true).").add()
                .append(new KeyedCodec<>("OnWindupStart", ActionList.CODEC), (a, v) -> a.onWindupStart = v, a -> a.onWindupStart)
                .documentation("Runs when the wind-up starts (telegraph VFX/anim).").add()
                .append(new KeyedCodec<>("RecoverySeconds", ScaledFloat.CODEC), (a, v) -> a.recoverySeconds = v, a -> a.recoverySeconds)
                .documentation("Post-cast recovery lockout in seconds (0 = none).").add()
                .append(new KeyedCodec<>("Buffer", BufferDef.CODEC), (a, v) -> a.buffer = v, a -> a.buffer)
                .documentation("Opt-in press buffering: a press rejected for a busy lane waits this long for the "
                        + "blocker to end instead of being dropped. Absent = never buffer.").add()
                .append(new KeyedCodec<>("OnLearn", ActionList.CODEC), (a, v) -> a.onLearn = v != null ? v : ActionList.EMPTY, a -> a.onLearn)
                .documentation("Runs on the learner right AFTER this ability enters their book — setup (a greeting, "
                        + "a granted passive, seeded AbilityData). Fires whether or not the Unlock gate is met; it hooks "
                        + "entering the book, not becoming castable. Not a cast: no targets, no cost/cooldown gate.").add()
                .append(new KeyedCodec<>("OnUnlearn", ActionList.CODEC), (a, v) -> a.onUnlearn = v != null ? v : ActionList.EMPTY, a -> a.onUnlearn)
                .documentation("Runs on the learner just BEFORE this ability leaves their book — teardown, while the "
                        + "slot (and its level/state) still exists. Stat modifiers this ability published are reclaimed "
                        + "automatically; this is for what the framework cannot know about.").add()
                .append(new KeyedCodec<>("Barrier", Codec.STRING), (a, v) -> a.barrierId = v, a -> a.barrierId)
                .documentation("Default barrier id this ability's SpawnBarrier raises when none is named; inheritable so child domains just set this.").add()
                .append(new KeyedCodec<>("Activation", Activation.CODEC), (a, v) -> a.activation = v, a -> a.activation).add()
                .append(new KeyedCodec<>("Triggers", new ArrayCodec<>(AbilityRegistries.TRIGGERS, Trigger[]::new)), (a, v) -> a.triggers = v, a -> a.triggers)
                .documentation("Event/hold triggers; allowed on any ability. Passive abilities are trigger-only.").add()
                .append(new KeyedCodec<>("States", new MapCodec<>(StateDef.CODEC, LinkedHashMap::new)), (a, v) -> a.states = v, a -> a.states)
                .documentation("Named states; the first declared is the default. Switch with ChangeState.").add()
                .append(new KeyedCodec<>("Moves", new MapCodec<>(MoveDef.CODEC, LinkedHashMap::new)), (a, v) -> a.moves = v, a -> a.moves)
                .documentation("Named sub-moves, each with its own cost/cooldown/conditions/unlock, dispatched "
                        + "through the caster's move bar (CastMove interaction) — declaration order is dispatch priority.").add()
                .append(new KeyedCodec<>("Combo", ComboDef.CODEC), (a, v) -> a.combo = v, a -> a.combo)
                .documentation("Stage chain with a chaining window (design doc 12). Replaces Execute.").add()
                .append(new KeyedCodec<>("Leveling", LevelingDef.CODEC), (a, v) -> a.leveling = v, a -> a.leveling)
                .documentation("XP curve (XpToNext, defaults to 100 * level), opt-in XP sources (Experience) and "
                        + "level-up hook actions (OnLevelUp). Only matters when MaxLevel > 1.").add()
                .append(new KeyedCodec<>("AIHints", AIHintsDef.CODEC), (a, v) -> a.aiHints = v, a -> a.aiHints).add()
                .append(new KeyedCodec<>("Lane", Codec.STRING), (a, v) -> a.lane = v != null ? v : "", a -> a.lane)
                .documentation("Concurrency lane this ability's own timeline occupies when it suspends (default \"Cast\").").add()
                .append(new KeyedCodec<>("Band", Codec.STRING), (a, v) -> a.band = v != null ? v : "", a -> a.band)
                .documentation("Priority band gating interruption (named tier Default/Item/Channel/ActiveState/External or an integer).").add()
                .append(new KeyedCodec<>("LanePolicy", Codec.STRING), (a, v) -> a.lanePolicy = v != null ? v : "", a -> a.lanePolicy)
                .documentation("Own-lane occupancy policy: \"Reject\" (default) or \"Replace\".").add()
                .build();
        CODEC = BuilderCodec.builder(AbilityAsset.class, AbilityAsset::new, ABSTRACT_CODEC).build();
        MAP_CODEC.register("Ability", AbilityAsset.class, CODEC);
    }
}
