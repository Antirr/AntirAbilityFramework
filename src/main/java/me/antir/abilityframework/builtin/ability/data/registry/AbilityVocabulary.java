package me.antir.abilityframework.builtin.ability.data.registry;

import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.logger.HytaleLogger;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.actions.resource.ICost;
import me.antir.abilityframework.builtin.ability.data.query.IQuerySource;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.keys.DataType;
import me.antir.abilityframework.data.Names;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.data.values.ValueLink;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The framework's global vocabulary: every term, action, cost, query source and data key an authored
 * ability may name.
 *
 * <ul>
 * <li>Static because term ids are baked into compiled values, so one id space must span every plugin,
 *     and the term read is a per-target hot path.</li>
 * <li>Host mods go through the {@code AbilityModule} facade, not this class.</li>
 * </ul>
 */
public final class AbilityVocabulary
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    // ======================== TERMS ========================
    /** Hot-path snapshots, replaced wholesale on register (copy-on-write), never written through. */
    private static volatile Term[] terms = Term.EMPTY_ARRAY;
    private static volatile Stage[] termStages = new Stage[0];
    private static volatile String[] termNames = new String[0];

    private static final Object2IntMap<String> TERM_IDS = new Object2IntOpenHashMap<>();
    /** Parameterised term families. Link-time only. */
    private static final Object2ObjectMap<String, Term.Binder> BINDERS = new Object2ObjectOpenHashMap<>();

    static
    {
        TERM_IDS.defaultReturnValue(-1);
    }

    private AbilityVocabulary() {}

    /** Re-registering a name keeps its id and swaps the implementation, so compiled programs stay valid. */
    public static synchronized int registerTerm(String name, Term term)
    {
        if (name == null || name.isEmpty()) throw new IllegalArgumentException("a term needs a name");
        if (term == null) throw new IllegalArgumentException("term '" + name + "' needs an implementation");

        Stage stage = term.getStage();
        if (stage == null) throw new IllegalArgumentException("term '" + name + "' needs a stage");

        int existing = TERM_IDS.getInt(name);
        if (existing >= 0)
        {
            Term[] swappedTerms = terms.clone();
            Stage[] swappedStages = termStages.clone();
            if (swappedStages[existing] != stage)
            {
                LOGGER.atWarning().log("term '%s' re-registered at stage %s, was %s; programs"
                    + " compiled against the old stage are stale until they recompile",
                    name, stage, swappedStages[existing]);
            }
            swappedTerms[existing] = term;
            swappedStages[existing] = stage;
            terms = swappedTerms;
            termStages = swappedStages;
            return existing;
        }

        int id = terms.length;
        Term[] grownTerms = Arrays.copyOf(terms, id + 1);
        Stage[] grownStages = Arrays.copyOf(termStages, id + 1);
        String[] grownNames = Arrays.copyOf(termNames, id + 1);
        grownTerms[id] = term;
        grownStages[id] = stage;
        grownNames[id] = name;
        terms = grownTerms;
        termStages = grownStages;
        termNames = grownNames;
        TERM_IDS.put(name, id);
        return id;
    }

    public static int registerTerm(String name, Stage stage, Term.Fn fn) {
        return registerTerm(name, Term.of(stage, fn));
    }

    /**
     * Registers a parameterised term family whose members are bound from authored text (e.g.
     * {@code Stat} binds {@code Stat.Strength}). The first mention binds and caches under the full name.
     */
    public static synchronized void registerTerm(String name, Term.Binder binder)
    {
        if (name == null || name.isEmpty()) throw new IllegalArgumentException("a term family needs a name");
        if (binder == null) throw new IllegalArgumentException("term family '" + name + "' needs a binder");
        BINDERS.put(name, binder);
    }

    /** The per-victim hot read. */
    public static Term term(int termId) {
        return terms[termId];
    }

    public static Stage termStage(int termId)
    {
        Stage[] snapshot = termStages;
        return termId >= 0 && termId < snapshot.length ? snapshot[termId] : Stage.CONST;
    }

    /** Id of an already-registered name, or -1. Binds nothing. */
    public static int termId(@Nullable String name)
    {
        if (name == null) return -1;
        synchronized (AbilityVocabulary.class)
        {
            return TERM_IDS.getInt(name);
        }
    }

    /**
     * The linker's lookup: the id for a term name, binding it through a family on first sight. A dotted
     * name splits at the first dot ({@code Stat.Target.Strength} asks {@code Stat} to bind
     * {@code Target.Strength}); a dotless name asks the family with an empty argument (its bare form,
     * e.g. {@code Construct}), and a family without one answers null.
     *
     * @return -1 when nothing claims the name (a link error)
     */
    public static synchronized int resolveTerm(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return -1;

        int existing = TERM_IDS.getInt(name);
        if (existing >= 0) return existing;

        int dot = name.indexOf('.');
        if (dot == 0 || dot == name.length() - 1) return -1;

        boolean bare = dot < 0;
        Term.Binder binder = BINDERS.get(bare ? name : name.substring(0, dot));
        if (binder == null) return -1;

        Term bound = binder.bind(bare ? "" : name.substring(dot + 1));
        return bound != null ? registerTerm(name, bound) : -1;
    }

    @Nullable
    public static String termName(int termId)
    {
        String[] snapshot = termNames;
        return termId >= 0 && termId < snapshot.length ? snapshot[termId] : null;
    }

    /** The latest stage of everything a value reads; at least {@link Stage#LEVEL} if it reads level. */
    public static Stage stageOf(@Nullable int[] termIds, boolean readsLevel)
    {
        Stage stage = readsLevel ? Stage.LEVEL : Stage.CONST;
        if (termIds == null) return stage;
        for (int termId : termIds)
            stage = stage.max(termStage(termId));
        return stage;
    }

    // ======================== ACTIONS ========================
    /** Every verb key an authored program may name. Parking actions register here too. */
    private static final Object2ObjectMap<String, ActionBuilder> ACTIONS = new Object2ObjectOpenHashMap<>();

    /**
     * What one authored key does when the compiler reaches it. It emits into the program rather than
     * returning an instruction, so structural verbs (charge ladders, branches with forward jumps) use
     * the same shape as simple ones; the codec overload of {@link #registerAction} wraps the simple case.
     */
    @FunctionalInterface
    public interface ActionBuilder
    {
        /**
         * @param body  whatever sat under the verb key: an object, a scalar, or null
         * @param entry the whole entry, so reserved sibling keys ({@code Then}, {@code Hang}) are readable
         */
        void build(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out);
    }

    /** What an {@link ActionBuilder} is handed; an interface so this layer does not depend on the compiler. */
    public interface AbilityCompile extends ValueLink
    {
        String abilityId();

        /**
         * A named list from the file-level {@code Tasks} block, or null. Lets a mod patch splice into a
         * list that would otherwise sit inside arrays out of its reach
         * ({@code "Tasks": { "+Name": [ ... ] }}). The verb decides how it combines with an inline body.
         */
        @Nullable
        default BsonValue task(String name) {
            return null;
        }

        /** Empty for the top-level {@code Execute}. Exposed so host resource kinds can scope cooldown keys. */
        String moveName();

        /**
         * Hoists costs into the activation gate (must be affordable before the cast starts), but only
         * on the certain path: file head, move head, top level of a list, a channel's pulse. Off that
         * path the call is dropped, since gating on an unreachable price would refuse legal casts.
         * Paying still happens in place.
         */
        void require(ICost... costs);

        /** Whether a nested block runs every time its encloser does; decides whether its costs hoist. */
        enum Reach
        {
            /** A channel's pulse body. Costs hoist. */
            CERTAIN,
            /** A branch arm, selector option, completion payload. Costs do not hoist. */
            CONDITIONAL
        }

        /** @return the new instruction's program counter */
        int emit(IAction action);

        /** The pc the next {@link #emit} will return (a forward jump's target). */
        int next();

        /** Names the instruction at a pc, so a parked cast reports it. */
        void tag(int pc, String name);

        /** An authored number: a scalar, a per-level array, or a formula. */
        default Value value(@Nullable BsonValue authored, String fieldName, float fallback) {
            return value(authored, fieldName, fallback, (String[]) null);
        }

        /**
         * Also tags the value with what it structurally is (e.g. {@code "Cost"} plus the resource), so
         * modifiers can match a class of numbers such as {@code ["Cost", "CursedEnergy", "Domain"]}.
         * Tag rather than rename the field: {@code FieldPath} has no prefix matching.
         */
        Value value(@Nullable BsonValue authored, String fieldName, float fallback, @Nullable String... tags);

        /** An authored comparison such as {@code "$Charge >= @MinTier"}. */
        Predicate predicate(@Nullable BsonValue authored, String fieldName);

        /** A nested block that cannot park and may be skipped. */
        default ActionList block(@Nullable BsonValue authored, String fieldName) {
            return block(authored, fieldName, Reach.CONDITIONAL);
        }

        /** Only a body that always runs (in the built-in vocabulary, a channel's pulse) passes {@link Reach#CERTAIN}. */
        ActionList block(@Nullable BsonValue authored, String fieldName, Reach reach);

        /**
         * Compiles a block into the enclosing flat program so it may park (a nested {@link #block}
         * cannot). Always {@link Reach#CONDITIONAL}.
         */
        void inline(@Nullable BsonValue authored);

        /**
         * Opens a stretch compiled here but run outside this cast (area hooks, state transitions,
         * construct end handlers). Inside it a {@code Stage.CAST} value binds one stage later and reads
         * live, since no cast scratch exists. Counted as a depth, so nesting is safe.
         */
        void beginDetached();

        void endDetached();

        /** A fresh window id, so one authored ladder's contributions replace rather than compound. */
        int window();

        /** The authored path errors are reported against. */
        void push(String segment);

        void pop();

        void error(String field, String message);
    }

    /** Re-registering a key replaces it without invalidating anything compiled against the name. */
    public static synchronized void registerAction(String key, ActionBuilder builder)
    {
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("an action needs a key");
        if (builder == null) throw new IllegalArgumentException("action '" + key + "' needs a builder");
        ACTIONS.put(key, builder);
    }

    /** For a leaf action whose whole body is an engine-decodable object. */
    public static <A extends IAction> void registerAction(String key, Class<A> type, BuilderCodec<A> codec)
    {
        if (codec == null) throw new IllegalArgumentException("action '" + key + "' needs a codec");
        registerAction(key, (body, entry, out) ->
        {
            // ExtraInfo must be non-null: BuilderCodec writes validation results to it.
            IAction action = codec.decode(body, ExtraInfo.THREAD_LOCAL.get());
            if (action != null) out.emit(action);
        });
    }

    /** Link time only. */
    @Nullable
    public static synchronized ActionBuilder action(@Nullable String key) {
        return key == null ? null : ACTIONS.get(key);
    }

    // ======================== CALLBACKS ========================
    /**
     * Java bodies an authored {@code { "Code": "jjh:slam_impl" }} instruction runs. A Java-built
     * definition registers its lambda under a minted name, so both paths compile the same way. Held by
     * interned index: programs bake the index and re-registering swaps the body under them.
     */
    private static volatile Consumer<AbilityContext>[] callbacks = newCallbackArray(0);
    private static volatile String[] callbackNames = new String[0];

    private static final Object2IntMap<String> CALLBACK_IDS = new Object2IntOpenHashMap<>();

    static
    {
        CALLBACK_IDS.defaultReturnValue(-1);
    }

    @SuppressWarnings("unchecked")
    private static Consumer<AbilityContext>[] newCallbackArray(int length) {
        return (Consumer<AbilityContext>[]) new Consumer[length];
    }

    /**
     * Reserves a name's index before anything registers it, so a file can name a callback a plugin
     * registers later. An index never filled warns once at execute.
     */
    public static synchronized int internCallback(String name)
    {
        if (name == null || name.isEmpty()) throw new IllegalArgumentException("a callback needs a name");

        int existing = CALLBACK_IDS.getInt(name);
        if (existing >= 0) return existing;

        int id = callbacks.length;
        callbacks = Arrays.copyOf(callbacks, id + 1);
        String[] grownNames = Arrays.copyOf(callbackNames, id + 1);
        grownNames[id] = name;
        callbackNames = grownNames;
        CALLBACK_IDS.put(name, id);
        return id;
    }

    /** Re-registering keeps the index, so compiled programs pick up the new body without a recompile. */
    public static synchronized int registerCallback(String name, Consumer<AbilityContext> fn)
    {
        if (fn == null) throw new IllegalArgumentException("callback '" + name + "' needs a body");

        int id = internCallback(name);
        Consumer<AbilityContext>[] swapped = callbacks.clone();
        swapped[id] = fn;
        callbacks = swapped;
        return id;
    }

    /** Null when the name was interned but never filled. */
    @Nullable
    public static Consumer<AbilityContext> callback(int id)
    {
        Consumer<AbilityContext>[] snapshot = callbacks;
        return id >= 0 && id < snapshot.length ? snapshot[id] : null;
    }

    public static String callbackName(int id)
    {
        String[] snapshot = callbackNames;
        return id >= 0 && id < snapshot.length ? snapshot[id] : "?";
    }

    // ======================== COSTS ========================
    /**
     * Every key a {@code Resources} block may name. Separate from actions because a cost must answer
     * "could this be paid" without paying, which keeps a block atomic and allows gate probes.
     */
    private static final Object2ObjectMap<String, CostBuilder> COSTS = new Object2ObjectOpenHashMap<>();

    /**
     * Returns the cost rather than emitting it: a whole block compiles to one instruction so every
     * check runs before the first payment.
     */
    @FunctionalInterface
    public interface CostBuilder
    {
        /**
         * @param abilityScoped authored at the file top rather than on a move (decides whether a
         *                      cooldown owns the ability's row or the move's)
         * @return null when it could not be built (having reported why)
         */
        @Nullable
        ICost build(@Nullable BsonValue body, AbilityCompile out, boolean abilityScoped);
    }

    /** Re-registering a key replaces it. */
    public static synchronized void registerCost(String key, CostBuilder builder)
    {
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("a resource needs a key");
        if (builder == null) throw new IllegalArgumentException("resource '" + key + "' needs a builder");
        COSTS.put(key, builder);
    }

    /** Link time only. */
    @Nullable
    public static synchronized CostBuilder cost(@Nullable String key) {
        return key == null ? null : COSTS.get(key);
    }

    public static synchronized boolean hasCost(@Nullable String key) {
        return key != null && COSTS.containsKey(key);
    }

    // ======================== QUERY SOURCES ========================
    /** Every key a {@code Query} may name: the shapes it sweeps and the sets it walks (host-extensible). */
    private static final Object2ObjectMap<String, QuerySourceBuilder> QUERY_SOURCES = new Object2ObjectOpenHashMap<>();

    /** Returns the source rather than emitting: a whole {@code Query} is one instruction. */
    @FunctionalInterface
    public interface QuerySourceBuilder
    {
        /** @return null when it could not be built (having reported why) */
        @Nullable
        IQuerySource build(@Nullable BsonValue body, AbilityCompile out);
    }

    /** Re-registering a key replaces it. */
    public static synchronized void registerQuerySource(String key, QuerySourceBuilder builder)
    {
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("a query source needs a key");
        if (builder == null) throw new IllegalArgumentException("query source '" + key + "' needs a builder");
        QUERY_SOURCES.put(key, builder);
    }

    /** Link time only. */
    @Nullable
    public static synchronized QuerySourceBuilder querySource(@Nullable String key) {
        return key == null ? null : QUERY_SOURCES.get(key);
    }

    public static synchronized boolean hasQuerySource(@Nullable String key) {
        return key != null && QUERY_SOURCES.containsKey(key);
    }

    /**
     * Names of everything a member-kind query produces (a limb, an affliction), one space across all
     * sources so {@code $Each} is one number. Ids are first-seen order and shift between runs: never
     * persist the number, persist the name.
     */
    public static final Names MEMBERS = new Names("query member", 1 << 20);

    public static int member(String name) {
        return MEMBERS.intern(name);
    }

    public static String memberName(int id) {
        return MEMBERS.name(id);
    }

    // ======================== REQUIREMENTS ========================
    /**
     * Every kind an {@code Unlock} block may name. A requirement answers about an entity with no cast
     * in hand. Kinds are registered by the modules that own the concepts (titles, skill nodes), so the
     * {@code ability} package names none of them.
     */
    private static final Object2ObjectMap<String, RequirementBuilder> REQUIREMENTS = new Object2ObjectOpenHashMap<>();

    /** Returns the requirement rather than emitting it; {@code UnlockCompiler} assembles the gate. */
    @FunctionalInterface
    public interface RequirementBuilder
    {
        /** @return null when it could not be built (having reported why) */
        @Nullable
        me.antir.abilityframework.builtin.ability.data.unlock.IRequirement build(
            @Nullable BsonValue body, AbilityCompile out);
    }

    /** Re-registering a key replaces it. */
    public static synchronized void registerRequirement(String key, RequirementBuilder builder)
    {
        if (key == null || key.isEmpty()) throw new IllegalArgumentException("a requirement needs a key");
        if (builder == null) throw new IllegalArgumentException("requirement '" + key + "' needs a builder");
        REQUIREMENTS.put(key, builder);
    }

    /** Link time only. */
    @Nullable
    public static synchronized RequirementBuilder requirement(@Nullable String key) {
        return key == null ? null : REQUIREMENTS.get(key);
    }

    /** Sorted, for unknown-kind diagnostics. */
    public static synchronized java.util.List<String> requirementKinds() {
        return sorted(REQUIREMENTS.keySet());
    }

    // ======================== COMPONENTS ========================
    /**
     * Allow-list of components an ability file may attach by name, so files cannot touch engine
     * internals. Markers registered via {@code AbilityModule.registerMarker} land here automatically,
     * under their class's simple name.
     */
    private static final Object2ObjectMap<String, ComponentSpec<?>> COMPONENTS = new Object2ObjectOpenHashMap<>();

    /** @param codec null when the component can be attached and removed but not configured from a file */
    public record ComponentSpec<T extends com.hypixel.hytale.component.Component<com.hypixel.hytale.server.core.universe.world.storage.EntityStore>>(
        String name,
        com.hypixel.hytale.component.ComponentType<com.hypixel.hytale.server.core.universe.world.storage.EntityStore, T> type,
        java.util.function.Supplier<T> factory,
        @Nullable BuilderCodec<T> codec)
    {
        public T create(@Nullable BsonValue body)
        {
            if (body == null || body.isNull() || this.codec == null) return this.factory.get();

            T decoded = this.codec.decode(body, ExtraInfo.THREAD_LOCAL.get());
            return decoded != null ? decoded : this.factory.get();
        }
    }

    /** Re-registering a name replaces it. */
    public static synchronized <T extends com.hypixel.hytale.component.Component<com.hypixel.hytale.server.core.universe.world.storage.EntityStore>> void registerComponent(
        String name, com.hypixel.hytale.component.ComponentType<com.hypixel.hytale.server.core.universe.world.storage.EntityStore, T> type,
        java.util.function.Supplier<T> factory, @Nullable BuilderCodec<T> codec)
    {
        if (name == null || name.isEmpty()) throw new IllegalArgumentException("an authorable component needs a name");
        if (type == null || factory == null) throw new IllegalArgumentException("component '" + name + "' needs a type and a factory");
        COMPONENTS.put(name, new ComponentSpec<>(name, type, factory, codec));
    }

    /** Link time only. */
    @Nullable
    public static synchronized ComponentSpec<?> component(@Nullable String name) {
        return name == null ? null : COMPONENTS.get(name);
    }

    /** Sorted, for unknown-name diagnostics. */
    public static synchronized java.util.List<String> componentNames() {
        return sorted(COMPONENTS.keySet());
    }

    // ======================== PAGES ========================
    /**
     * Allow-list of custom UI pages an ability file may open by name. The engine's page table does not
     * fit: its supplier needs an {@code InteractionContext} a cast does not have.
     */
    private static final Object2ObjectMap<String, PageOpener> PAGES = new Object2ObjectOpenHashMap<>();

    /**
     * Builds the page; the verb handles opening it (refusing when a page is already up, etc.).
     *
     * @return null to open nothing (a normal answer, not an error)
     */
    @FunctionalInterface
    public interface PageOpener
    {
        @Nullable
        com.hypixel.hytale.server.core.entity.entities.player.pages.CustomUIPage create(
            com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> ref,
            com.hypixel.hytale.component.ComponentAccessor<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> store,
            com.hypixel.hytale.server.core.universe.PlayerRef player);
    }

    /** Re-registering a name replaces it. */
    public static synchronized void registerPage(String name, PageOpener opener)
    {
        if (name == null || name.isEmpty()) throw new IllegalArgumentException("an openable page needs a name");
        if (opener == null) throw new IllegalArgumentException("page '" + name + "' needs an opener");
        PAGES.put(name, opener);
    }

    /** Link time only. */
    @Nullable
    public static synchronized PageOpener page(@Nullable String name) {
        return name == null ? null : PAGES.get(name);
    }

    /** Sorted, for unknown-name diagnostics. */
    public static synchronized java.util.List<String> pageNames() {
        return sorted(PAGES.keySet());
    }

    // ======================== HUDS ========================
    /**
     * HUD readouts an ability file may show by name. Separate from {@link #PAGES}: a HUD is passive,
     * stacks, and stays until removed, where a page is modal. Behaviour lives in {@code Huds}.
     */
    private static final Object2ObjectMap<String, me.antir.abilityframework.builtin.ability.api.Huds.HudFactory> HUDS =
        new Object2ObjectOpenHashMap<>();

    /** Re-registering a name replaces it. */
    public static synchronized void registerHud(String name,
        me.antir.abilityframework.builtin.ability.api.Huds.HudFactory factory)
    {
        if (name == null || name.isEmpty()) throw new IllegalArgumentException("a nameable HUD needs a name");
        if (factory == null) throw new IllegalArgumentException("HUD '" + name + "' needs a factory");
        HUDS.put(name, factory);
    }

    /** Link time only. */
    @Nullable
    public static synchronized me.antir.abilityframework.builtin.ability.api.Huds.HudFactory hud(@Nullable String name) {
        return name == null ? null : HUDS.get(name);
    }

    /** Sorted, for unknown-name diagnostics. */
    public static synchronized java.util.List<String> hudNames() {
        return sorted(HUDS.keySet());
    }

    /** A fresh case-insensitively sorted copy, for the unknown-name diagnostics above. */
    private static java.util.List<String> sorted(java.util.Collection<String> names)
    {
        java.util.List<String> out = new java.util.ArrayList<>(names);
        out.sort(String::compareToIgnoreCase);
        return out;
    }

    // ======================== DATA KEYS ========================
    /**
     * Every registered {@link DataKey}, by id. Registration is code-only; a numeric key also installs
     * the matching {@code $Name} term (see {@link #registerNumberKey}).
     */
    private static volatile DataKey[] keys = DataKey.EMPTY_ARRAY;

    private static final Object2IntMap<String> KEY_IDS = new Object2IntOpenHashMap<>();

    static
    {
        KEY_IDS.defaultReturnValue(-1);
    }

    /**
     * A key with no formula surface (Java-only data). Re-registering a name keeps the id, so compiled
     * programs and construct carry lists stay valid.
     */
    public static synchronized DataKey registerKey(String name, DataKey.Scope scope, float identity) {
        return registerKey(name, scope, identity, -Float.MAX_VALUE, Float.MAX_VALUE);
    }

    public static synchronized DataKey registerKey(String name, DataKey.Scope scope, float identity, float min, float max) {
        return registerKey(name, scope, DataKey.Lifetime.PERSISTENT, identity, min, max);
    }

    /** Shorter overloads default to {@link DataKey.Lifetime#PERSISTENT}: losing saved state must be asked for. */
    public static synchronized DataKey registerKey(String name, DataKey.Scope scope, DataKey.Lifetime lifetime,
                                                   float identity, float min, float max)
    {
        if (name == null || name.isEmpty()) throw new IllegalArgumentException("a data key needs a name");
        if (scope == null) throw new IllegalArgumentException("data key '" + name + "' needs a scope");

        int existing = KEY_IDS.getInt(name);
        if (existing >= 0)
        {
            DataKey previous = keys[existing];
            if (previous.scope() != scope)
            {
                LOGGER.atWarning().log("data key '%s' re-registered at scope %s, was %s; anything"
                    + " already holding the old scope is stale", name, scope, previous.scope());
            }
            // A lifetime change silently drops (or starts keeping) saved data on the next write.
            if (previous.lifetime() != lifetime)
            {
                LOGGER.atWarning().log("data key '%s' re-registered with lifetime %s, was %s;"
                    + " already-saved values follow the NEW rule", name, lifetime, previous.lifetime());
            }
            DataKey[] swapped = keys.clone();
            swapped[existing] = new DataKey(existing, name, scope, lifetime, identity, min, max);
            keys = swapped;
            return swapped[existing];
        }

        int id = keys.length;
        DataKey key = new DataKey(id, name, scope, lifetime, identity, min, max);
        DataKey[] grown = Arrays.copyOf(keys, id + 1);
        grown[id] = key;
        keys = grown;
        KEY_IDS.put(name, id);
        return key;
    }

    /**
     * Registers a key and the {@code $Name} term that reads it. {@code stage} is the term's binding
     * stage: a key written mid-cast (e.g. {@code Output}) must be {@link Stage#TICK}.
     */
    public static DataKey registerNumberKey(String name, DataKey.Scope scope, float identity, Stage stage) {
        return registerNumberKey(name, scope, identity, stage, -Float.MAX_VALUE, Float.MAX_VALUE);
    }

    public static DataKey registerNumberKey(String name, DataKey.Scope scope, float identity, Stage stage, float min, float max) {
        return registerNumberKey(name, scope, DataKey.Lifetime.PERSISTENT, identity, stage, min, max);
    }

    public static DataKey registerNumberKey(String name, DataKey.Scope scope, DataKey.Lifetime lifetime,
                                            float identity, Stage stage, float min, float max)
    {
        DataKey key = registerKey(name, scope, lifetime, identity, min, max);
        registerTerm(name, stage, (ctx, target) -> ctx.read(key, target));
        return key;
    }

    @Nullable
    public static DataKey key(@Nullable String name)
    {
        if (name == null) return null;
        synchronized (AbilityVocabulary.class)
        {
            int id = KEY_IDS.getInt(name);
            return id < 0 ? null : keys[id];
        }
    }

    /** The hot read path. */
    @Nullable
    public static DataKey key(int id)
    {
        DataKey[] snapshot = keys;
        return id >= 0 && id < snapshot.length ? snapshot[id] : null;
    }

    public static int keyCount() {
        return keys.length;
    }

    // ======================== DATA TYPES ========================
    /**
     * Every registered {@link DataType} (a record in {@code AbilityRecordsComponent}), in its own id
     * space separate from {@link #keys}.
     */
    private static volatile DataType<?>[] dataTypes = DataType.EMPTY_ARRAY;

    private static final Object2IntMap<String> DATA_TYPE_IDS = new Object2IntOpenHashMap<>();

    /**
     * Only read to warn: a type registered after any entity decoded cannot claim rows already in an
     * unresolved pile, so they stay invisible until the next load.
     */
    private static volatile boolean recordsDecoded;

    static
    {
        DATA_TYPE_IDS.defaultReturnValue(-1);
    }

    /** One record per entity. */
    public static <T> DataType<T> registerDataType(String name, Class<T> type, DataKey.Lifetime lifetime) {
        return registerDataType(name, type, lifetime, null, null);
    }

    /**
     * A small table of records per entity, each row identified by a string the row carries.
     *
     * @param rowFactory builds a row already carrying the key it was asked for
     */
    public static <T> DataType<T> registerKeyedDataType(String name, Class<T> type, DataKey.Lifetime lifetime,
                                                        Function<T, String> keyOf, Function<String, T> rowFactory)
    {
        if (keyOf == null || rowFactory == null)
        {
            throw new IllegalArgumentException("keyed data type '" + name + "' needs both a key"
                + " reader and a row factory");
        }
        return registerDataType(name, type, lifetime, keyOf, rowFactory);
    }

    /**
     * Re-registering a name keeps the id; re-registering it with a different class throws at setup
     * rather than failing a cast on the next read.
     */
    private static synchronized <T> DataType<T> registerDataType(String name, Class<T> type, DataKey.Lifetime lifetime,
                                                                 @Nullable Function<T, String> keyOf,
                                                                 @Nullable Function<String, T> rowFactory)
    {
        if (name == null || name.isEmpty()) throw new IllegalArgumentException("a data type needs a name");
        if (type == null) throw new IllegalArgumentException("data type '" + name + "' needs a class");

        if (recordsDecoded)
        {
            LOGGER.atWarning().log("data type '%s' registered after entities began decoding; rows"
                + " already read are kept but stay invisible until the next load. Register data"
                + " types at module setup", name);
        }

        int existing = DATA_TYPE_IDS.getInt(name);
        if (existing >= 0)
        {
            DataType<?> previous = dataTypes[existing];
            if (previous.type() != type)
            {
                throw new IllegalStateException("data type '" + name + "' re-registered as "
                    + type.getName() + ", was " + previous.type().getName() + "; two plugins have"
                    + " taken the same name and whichever loses would read the other's rows");
            }
            // A lifetime change silently drops (or starts keeping) saved data on the next write.
            if (previous.lifetime() != lifetime)
            {
                LOGGER.atWarning().log("data type '%s' re-registered with lifetime %s, was %s;"
                    + " already-saved records follow the NEW rule", name, lifetime, previous.lifetime());
            }

            DataType<T> replacement = new DataType<>(existing, name, type, lifetime, keyOf, rowFactory);
            DataType<?>[] swapped = dataTypes.clone();
            swapped[existing] = replacement;
            dataTypes = swapped;
            return replacement;
        }

        int id = dataTypes.length;
        DataType<T> registered = new DataType<>(id, name, type, lifetime, keyOf, rowFactory);
        DataType<?>[] grown = Arrays.copyOf(dataTypes, id + 1);
        grown[id] = registered;
        dataTypes = grown;
        DATA_TYPE_IDS.put(name, id);
        return registered;
    }

    @Nullable
    public static DataType<?> dataType(@Nullable String name)
    {
        if (name == null) return null;
        synchronized (AbilityVocabulary.class)
        {
            int id = DATA_TYPE_IDS.getInt(name);
            return id < 0 ? null : dataTypes[id];
        }
    }

    /** The hot read path. */
    @Nullable
    public static DataType<?> dataType(int id)
    {
        DataType<?>[] snapshot = dataTypes;
        return id >= 0 && id < snapshot.length ? snapshot[id] : null;
    }

    /** Called by {@code AbilityRecordsComponent} the first time one decodes. */
    public static void markRecordsDecoded() {
        recordsDecoded = true;
    }
}
