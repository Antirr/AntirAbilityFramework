package me.antir.abilityframework.builtin.ability.data.actions;

import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * Declarative description of an action's authored body, from which the compiler reads keys, interns
 * field names ({@code <ClassSimpleName>.<Key>}), applies defaults and resolves assets.
 * {@link StructuralTags} attaches structural tags to every number.
 *
 * <pre>
 * public final class Explosion implements IAction
 * {
 *     public static final Fields&lt;Explosion&gt; F = Fields.of(Explosion.class, Explosion::new)
 *         .value("Radius")
 *         .optional("Damage")
 *         .optional("BlockDamage", 1f)
 *         .asset("Cause", DAMAGE_CAUSE)
 *         .bool("DestroyBlocks", false)
 *         .word("Protect", "None", "Containers")
 *         .check((r, out) -&gt; { … });
 *
 *     private final Value radius;
 *     private final Value damage;
 *
 *     private Explosion(Fields.Read r)
 *     {
 *         this.radius = r.value("Radius");
 *         this.damage = r.optional("Damage");
 *     }
 * }
 * </pre>
 *
 * <ul>
 * <li>The factory reads the resolved body by name so action fields stay final (actions are shared
 *     flyweights in a published program).</li>
 * <li>{@link #value} always resolves, even when unwritten, so modifiers still reach a number resting
 *     at its default. {@link #optional} is null when absent, for keys whose absence means "do not do
 *     that at all".</li>
 * </ul>
 */
public final class Fields<T extends IAction> implements AbilityVocabulary.ActionBuilder
{
    // ======================== CONTRACTS ========================
    /** Builds the action from its resolved body. Returns null to emit nothing. */
    @FunctionalInterface
    public interface Factory<T extends IAction>
    {
        @Nullable
        T create(Read r);
    }

    /** A rule ACROSS fields, which no single declaration can express. */
    @FunctionalInterface
    public interface Check
    {
        void validate(Read r, AbilityCompile out);
    }

    /** Resolves an asset id to its index, and names the kind for the failure message. */
    public static final class AssetLookup
    {
        private final String kind;
        private final ToIntFunction<String> index;

        private AssetLookup(String kind, ToIntFunction<String> index)
        {
            this.kind = kind;
            this.index = index;
        }

        public static AssetLookup of(String kind, ToIntFunction<String> index) {
            return new AssetLookup(kind, index);
        }
    }

    public static final AssetLookup DAMAGE_CAUSE = AssetLookup.of("damage cause",
        name -> DamageCause.getAssetMap() == null ? -1 : DamageCause.getAssetMap().getIndex(name));

    /** The resolved body, read by name. */
    public interface Read
    {
        /** Never null; rests at its default if unwritten. */
        Value value(String name);

        /** Null exactly when the key was absent. */
        @Nullable
        Value optional(String name);

        /** The asset's index, or 0 when the key was absent. */
        int asset(String name);

        /** The accepted spelling, or the default. */
        String word(String name);

        String str(String name);

        boolean bool(String name);

        Subject subject(String name);

        boolean has(String name);

        /** The whole entry, for a reserved sibling key outside the verb's own body. */
        BsonDocument entry();

        /** The verb's own body, for sub-structures a declaration cannot express. */
        @Nullable
        BsonDocument body();

        /**
         * The compiler, for helpers that report their own errors. Prefer {@link #error}, which also
         * fails the action.
         */
        AbilityCompile out();

        void error(String field, String message);
    }

    // ======================== DECLARATION ========================
    private static final byte K_VALUE = 0;
    private static final byte K_OPTIONAL = 1;
    private static final byte K_ASSET = 2;
    private static final byte K_WORD = 3;
    private static final byte K_STR = 4;
    private static final byte K_BOOL = 5;
    private static final byte K_SUBJECT = 6;

    private static final class Spec
    {
        final String name;
        final String fieldName;
        final byte kind;
        final float number;
        @Nullable
        final Object fallback;
        @Nullable
        final AssetLookup lookup;
        @Nullable
        final String[] words;
        /** Non-null when absence is a load error, carrying the message to print. */
        @Nullable
        String requiredMessage;

        Spec(String name, String fieldName, byte kind, float number, @Nullable Object fallback,
             @Nullable AssetLookup lookup, @Nullable String[] words)
        {
            this.name = name;
            this.fieldName = fieldName;
            this.kind = kind;
            this.number = number;
            this.fallback = fallback;
            this.lookup = lookup;
            this.words = words;
        }
    }

    private final String prefix;
    private final Factory<T> factory;
    private final List<Spec> specs = new ArrayList<>();
    private final Object2IntMap<String> byName = new Object2IntOpenHashMap<>();
    private final List<Check> checks = new ArrayList<>();

    private Fields(String prefix, Factory<T> factory)
    {
        this.prefix = prefix;
        this.factory = factory;
        this.byName.defaultReturnValue(-1);
    }

    /**
     * Opens a declaration. The class's simple name is the field prefix (not the registered key, since
     * several classes are registered under two keys and must keep one field namespace).
     */
    public static <T extends IAction> Fields<T> of(Class<T> type, Factory<T> factory)
    {
        if (type == null) throw new IllegalArgumentException("a declaration needs its action class");
        if (factory == null) throw new IllegalArgumentException("a declaration needs a factory");
        return new Fields<>(type.getSimpleName(), factory);
    }

    private Fields<T> add(Spec spec)
    {
        if (this.byName.containsKey(spec.name))
            throw new IllegalArgumentException(this.prefix + " declares '" + spec.name + "' twice");
        this.byName.put(spec.name, this.specs.size());
        this.specs.add(spec);
        return this;
    }

    /** An authored number, resting at zero when unwritten. */
    public Fields<T> value(String name) {
        return value(name, 0.0f);
    }

    /** An authored number, resting at {@code fallback} when unwritten. */
    public Fields<T> value(String name, float fallback) {
        return add(new Spec(name, this.prefix + "." + name, K_VALUE, fallback, null, null, null));
    }

    /** An authored number that is null when the key is absent. */
    public Fields<T> optional(String name) {
        return optional(name, 0.0f);
    }

    /** {@code fallback} is used when the key is written but holds nothing readable. */
    public Fields<T> optional(String name, float fallback) {
        return add(new Spec(name, this.prefix + "." + name, K_OPTIONAL, fallback, null, null, null));
    }

    /** An asset named by id, resolved to its index at load so a misspelling fails there. */
    public Fields<T> asset(String name, AssetLookup lookup) {
        return add(new Spec(name, this.prefix + "." + name, K_ASSET, 0.0f, null, lookup, null));
    }

    /** One of a fixed set of spellings; the first is the default. */
    public Fields<T> word(String name, String... accepted)
    {
        if (accepted == null || accepted.length == 0)
            throw new IllegalArgumentException(this.prefix + "." + name + " accepts no words");
        return add(new Spec(name, this.prefix + "." + name, K_WORD, 0.0f, accepted[0], null, accepted));
    }

    public Fields<T> str(String name, @Nullable String fallback) {
        return add(new Spec(name, this.prefix + "." + name, K_STR, 0.0f, fallback, null, null));
    }

    public Fields<T> bool(String name, boolean fallback) {
        return add(new Spec(name, this.prefix + "." + name, K_BOOL, 0.0f, fallback, null, null));
    }

    public Fields<T> subject(String name, Subject fallback) {
        return add(new Spec(name, this.prefix + "." + name, K_SUBJECT, 0.0f, fallback, null, null));
    }

    /** Makes the field just declared mandatory, failing the load with this message when absent. */
    public Fields<T> required(String message)
    {
        if (this.specs.isEmpty()) throw new IllegalStateException(this.prefix + " has no field to require");
        this.specs.get(this.specs.size() - 1).requiredMessage = message;
        return this;
    }

    /** A rule spanning several fields. */
    public Fields<T> check(Check check)
    {
        if (check != null) this.checks.add(check);
        return this;
    }

    // ======================== COMPILATION ========================
    @Override
    public void build(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        Resolved resolved = new Resolved(entry, out);
        resolved.read(body);
        if (resolved.failed) return;

        for (int i = 0; i < this.checks.size(); i++)
        {
            this.checks.get(i).validate(resolved, out);
            if (resolved.failed) return;
        }

        T action = this.factory.create(resolved);
        if (action != null) out.emit(action);
    }

    /** One action's body, resolved. Compile-time only, so boxing is fine. */
    private final class Resolved implements Read
    {
        private final BsonDocument entry;
        private final AbilityCompile out;
        private final Object[] slots = new Object[Fields.this.specs.size()];
        private final boolean[] written = new boolean[Fields.this.specs.size()];
        @Nullable
        private BsonDocument config;
        private boolean failed;

        Resolved(BsonDocument entry, AbilityCompile out)
        {
            this.entry = entry;
            this.out = out;
        }

        void read(@Nullable BsonValue body)
        {
            // A bare scalar body is the first declared field: { "Delay": 0.5 } means
            // { "Delay": { "Time": 0.5 } }.
            boolean scalar = Bson.isScalar(body);
            BsonDocument config = scalar ? null : Bson.asDoc(body);
            this.config = config;

            List<Spec> declared = Fields.this.specs;
            for (int i = 0; i < declared.size(); i++)
            {
                Spec spec = declared.get(i);
                BsonValue authored = scalar
                    ? (i == 0 ? body : null)
                    : Bson.get(config, spec.name);
                boolean present = authored != null && !authored.isNull();
                this.written[i] = present;

                if (!present && spec.requiredMessage != null)
                {
                    error(spec.name, spec.requiredMessage);
                    return;
                }
                this.slots[i] = resolve(spec, authored, config, present);
                if (this.failed) return;
            }
        }

        @Nullable
        private Object resolve(Spec spec, @Nullable BsonValue authored, @Nullable BsonDocument config,
                               boolean present)
        {
            switch (spec.kind)
            {
                case K_VALUE:
                    return Fields.this.valueOf(this.out, spec, authored);
                case K_OPTIONAL:
                    return present ? Fields.this.valueOf(this.out, spec, authored) : null;
                case K_ASSET:
                    return asset(spec, config);
                case K_WORD:
                    return word(spec, config);
                case K_STR:
                    return Bson.str(config, spec.name, (String) spec.fallback);
                case K_BOOL:
                    return Bson.bool(config, spec.name, (Boolean) spec.fallback);
                case K_SUBJECT:
                    return Subject.of(config, spec.name, this.out, (Subject) spec.fallback);
                default:
                    return null;
            }
        }

        private Integer asset(Spec spec, @Nullable BsonDocument config)
        {
            String named = Bson.str(config, spec.name, null);
            if (named == null || named.isEmpty() || spec.lookup == null) return 0;

            int index = spec.lookup.index.applyAsInt(named);
            if (index < 0)
            {
                error(spec.name, "'" + named + "' is not a " + spec.lookup.kind);
                return 0;
            }
            return index;
        }

        private String word(Spec spec, @Nullable BsonDocument config)
        {
            String[] accepted = spec.words;
            String authored = Bson.str(config, spec.name, accepted[0]);
            for (String candidate : accepted)
            {
                if (candidate.equalsIgnoreCase(authored)) return candidate;
            }
            error(spec.name, Bson.badWord(authored, spec.name, accepted));
            return accepted[0];
        }

        private int indexOf(String name)
        {
            int index = Fields.this.byName.getInt(name);
            if (index < 0)
                throw new IllegalArgumentException(Fields.this.prefix + " has no declared field '" + name + "'");
            return index;
        }

        @Override
        public Value value(String name) {
            return (Value) this.slots[indexOf(name)];
        }

        @Nullable
        @Override
        public Value optional(String name) {
            return (Value) this.slots[indexOf(name)];
        }

        @Override
        public int asset(String name) {
            Object slot = this.slots[indexOf(name)];
            return slot == null ? 0 : (Integer) slot;
        }

        @Override
        public String word(String name) {
            return (String) this.slots[indexOf(name)];
        }

        @Override
        public String str(String name) {
            return (String) this.slots[indexOf(name)];
        }

        @Override
        public boolean bool(String name) {
            Object slot = this.slots[indexOf(name)];
            return slot != null && (Boolean) slot;
        }

        @Override
        public Subject subject(String name) {
            return (Subject) this.slots[indexOf(name)];
        }

        @Override
        public boolean has(String name) {
            return this.written[indexOf(name)];
        }

        @Override
        public BsonDocument entry() {
            return this.entry;
        }

        @Nullable
        @Override
        public BsonDocument body() {
            return this.config;
        }

        @Override
        public AbilityCompile out() {
            return this.out;
        }

        @Override
        public void error(String field, String message)
        {
            this.failed = true;
            this.out.error(field, message);
        }
    }

    private Value valueOf(AbilityCompile out, Spec spec, @Nullable BsonValue authored) {
        return out.value(authored, spec.fieldName, spec.number, StructuralTags.of(spec.fieldName));
    }
}
