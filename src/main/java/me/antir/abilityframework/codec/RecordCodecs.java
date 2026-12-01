package me.antir.abilityframework.codec;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;

import javax.annotation.Nullable;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Derives a {@code BuilderCodec} and a deep copy from a class's {@link Persist}-annotated fields, so
 * a new piece of stored state costs a declaration instead of a codec, a {@code clone} and a
 * constructor that have to be kept in step by hand.
 *
 * <pre>
 * public final class TameRecord
 * {
 *     &#64;Persist(doc = "Whether the taming step is done.") public boolean tamed;
 *     &#64;Persist(name = "Type")                            public String type = "";
 *     &#64;Persist                                           public int timesSummoned;
 *     int cachedRow;   // no annotation: never written, never copied
 * }
 *
 * RecordSchema&lt;TameRecord&gt; schema = RecordCodecs.of(TameRecord.class);
 * </pre>
 *
 * <h2>Everything it refuses, it refuses loudly</h2>
 * An unsupported field type, a final field, a missing no-arg constructor and a reference cycle are
 * all exceptions thrown the moment the schema is built, which is plugin setup. The alternative — a
 * field quietly skipped because nothing knew how to write it — is a value that disappears on the
 * next save and shows up as a bug report about lost progress weeks later. There is no silent path
 * through this class.
 *
 * <h2>What it supports</h2>
 * The primitives and their boxes, {@code String}, {@code UUID}, any enum, arrays of those, another
 * {@code Persist}-annotated class, and arrays of those. Deliberately NOT {@code List} or {@code Map}:
 * both need an element codec that erasure has already thrown away at the point the schema is built,
 * and guessing is how you get a collection that round-trips as empty.
 *
 * @see Persist
 * @see RecordSchema
 */
public final class RecordCodecs
{
    private static final Map<Class<?>, RecordSchema<?>> CACHE = new ConcurrentHashMap<>();

    /**
     * Classes whose schema is mid-derivation on this thread.
     *
     * <p>A record that reaches itself, directly or through another, would recurse until the stack
     * gave out and report it as a {@code StackOverflowError} in the codec layer. Named here, the
     * same mistake reports as the cycle it is, with the path that made it.
     */
    private static final ThreadLocal<Deque<Class<?>>> IN_PROGRESS = ThreadLocal.withInitial(ArrayDeque::new);

    private RecordCodecs() {}

    /**
     * The schema for a record class, derived once and cached.
     *
     * <p>Safe to call from a static initializer, which is where most registrations end up.
     */
    @SuppressWarnings("unchecked")
    public static <T> RecordSchema<T> of(Class<T> type)
    {
        RecordSchema<?> cached = CACHE.get(type);
        if (cached != null) return (RecordSchema<T>) cached;

        RecordSchema<T> built = derive(type);
        // putIfAbsent, not put: two threads racing on the same class both produce a correct schema,
        // and everything downstream identifies a record type by its CLASS, so the loser's copy would
        // be a second codec for the same shape rather than a wrong one. Keeping the first is free.
        RecordSchema<?> raced = CACHE.putIfAbsent(type, built);
        return raced != null ? (RecordSchema<T>) raced : built;
    }

    // ======================== DERIVATION ========================
    private static <T> RecordSchema<T> derive(Class<T> type)
    {
        Deque<Class<?>> stack = IN_PROGRESS.get();
        if (stack.contains(type))
        {
            throw new IllegalArgumentException("record " + type.getName() + " reaches itself: "
                + describeCycle(stack, type) + "; a record cannot contain its own type");
        }

        stack.addLast(type);
        try
        {
            return deriveUnguarded(type);
        }
        finally
        {
            stack.removeLast();
        }
    }

    private static <T> RecordSchema<T> deriveUnguarded(Class<T> type)
    {
        Supplier<T> factory = factoryFor(type);
        T prototype = factory.get();

        List<Field> fields = persistedFields(type);
        if (fields.isEmpty())
        {
            throw new IllegalArgumentException(type.getName() + " has no @Persist fields; a record"
                + " with nothing to store is a mistake rather than an empty schema");
        }

        BuilderCodec.Builder<T> builder = BuilderCodec.builder(type, factory);
        List<RecordSchema.Slot> slots = new ArrayList<>(fields.size());
        for (Field field : fields) append(builder, field, prototype, slots);

        return new RecordSchema<>(type, factory, builder.build(), slots.toArray(new RecordSchema.Slot[0]));
    }

    /**
     * Every annotated field, superclass first.
     *
     * <p>Superclass first so a shared base's keys keep their place in the document when a subclass
     * gains a field, which keeps a generated schema diff readable. Order has no bearing on decoding:
     * a BSON document is keyed, not positional.
     */
    private static List<Field> persistedFields(Class<?> type)
    {
        List<Class<?>> chain = new ArrayList<>();
        for (Class<?> at = type; at != null && at != Object.class; at = at.getSuperclass()) chain.add(0, at);

        List<Field> out = new ArrayList<>();
        for (Class<?> at : chain)
        {
            for (Field field : at.getDeclaredFields())
            {
                if (field.getAnnotation(Persist.class) == null) continue;
                if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) continue;

                if (Modifier.isFinal(field.getModifiers()))
                {
                    throw new IllegalArgumentException("@Persist field " + at.getSimpleName() + "."
                        + field.getName() + " is final; a decoded record is built empty and filled"
                        + " field by field, so every persisted field has to be writable");
                }
                if (Modifier.isTransient(field.getModifiers()))
                {
                    throw new IllegalArgumentException("@Persist field " + at.getSimpleName() + "."
                        + field.getName() + " is transient; drop one or the other, because the two"
                        + " say opposite things about whether it is stored");
                }

                field.setAccessible(true);
                out.add(field);
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static <T> void append(BuilderCodec.Builder<T> builder, Field field, T prototype, List<RecordSchema.Slot> slots)
    {
        Persist persist = field.getAnnotation(Persist.class);
        String key = persist.name().isEmpty() ? capitalize(field.getName()) : persist.name();
        Mapping mapping = mapping(field);

        Object fallback = read(field, prototype);
        boolean always = persist.always();

        // The whole of the omit-at-default rule: a getter answering null is a field BuilderField skips
        // (it writes only a non-null value), and a key that is not in the document never reaches the
        // setter, so the fresh instance's own value stands. One rule, stated once, in both directions.
        Function<T, Object> getter = holder ->
        {
            Object value = read(field, holder);
            return !always && sameValue(value, fallback) ? null : value;
        };
        BiConsumer<T, Object> setter = (holder, value) -> write(field, holder, value == null ? fallback : value);

        builder.append(new KeyedCodec<>(key, (Codec<Object>) mapping.codec), setter, getter)
            .documentation(persist.doc().isEmpty() ? field.getName() : persist.doc())
            .add();

        slots.add(new RecordSchema.Slot(field, key, mapping.copy));
    }

    // ======================== TYPE MAPPING ========================
    /** A field's codec, and what a copy has to do with its value. */
    private static final class Mapping
    {
        final Codec<?> codec;
        @Nullable
        final UnaryOperator<Object> copy;

        Mapping(Codec<?> codec, @Nullable UnaryOperator<Object> copy)
        {
            this.codec = codec;
            this.copy = copy;
        }
    }

    private static Mapping mapping(Field field)
    {
        Class<?> type = field.getType();

        if (type == boolean.class || type == Boolean.class) return new Mapping(Codec.BOOLEAN, null);
        if (type == int.class || type == Integer.class) return new Mapping(Codec.INTEGER, null);
        if (type == long.class || type == Long.class) return new Mapping(Codec.LONG, null);
        if (type == float.class || type == Float.class) return new Mapping(Codec.FLOAT, null);
        if (type == double.class || type == Double.class) return new Mapping(Codec.DOUBLE, null);
        if (type == byte.class || type == Byte.class) return new Mapping(Codec.BYTE, null);
        if (type == short.class || type == Short.class) return new Mapping(Codec.SHORT, null);
        if (type == String.class) return new Mapping(Codec.STRING, null);
        if (type == UUID.class) return new Mapping(Codec.UUID_STRING, null);

        if (type.isEnum()) return new Mapping(enumCodec(type), null);

        if (type == String[].class) return new Mapping(Codec.STRING_ARRAY, v -> ((String[]) v).clone());
        if (type == int[].class) return new Mapping(Codec.INT_ARRAY, v -> ((int[]) v).clone());
        if (type == long[].class) return new Mapping(Codec.LONG_ARRAY, v -> ((long[]) v).clone());
        if (type == float[].class) return new Mapping(Codec.FLOAT_ARRAY, v -> ((float[]) v).clone());
        if (type == double[].class) return new Mapping(Codec.DOUBLE_ARRAY, v -> ((double[]) v).clone());
        if (type == byte[].class) return new Mapping(Codec.BYTE_ARRAY, v -> ((byte[]) v).clone());

        if (type.isArray() && isRecordClass(type.getComponentType())) return nestedArray(type.getComponentType());
        if (isRecordClass(type)) return nested(type);

        throw new IllegalArgumentException("@Persist field " + field.getDeclaringClass().getSimpleName()
            + "." + field.getName() + " is a " + type.getName() + ", which has no codec here."
            + " Supported: primitives and their boxes, String, UUID, enums, arrays of those, another"
            + " @Persist class, and arrays of those. A List or Map has to be an array instead —"
            + " erasure has already lost the element type by now.");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Codec<?> enumCodec(Class<?> type) {
        return new EnumCodec((Class) type);
    }

    @SuppressWarnings("unchecked")
    private static <E> Mapping nested(Class<E> type)
    {
        RecordSchema<E> schema = of(type);
        return new Mapping(schema.codec(), value -> schema.copy((E) value));
    }

    @SuppressWarnings("unchecked")
    private static <E> Mapping nestedArray(Class<E> component)
    {
        RecordSchema<E> schema = of(component);
        Codec<E[]> codec = new ArrayCodec<>(schema.codec(), length -> (E[]) Array.newInstance(component, length));
        return new Mapping(codec, value ->
        {
            E[] source = (E[]) value;
            E[] out = (E[]) Array.newInstance(component, source.length);
            for (int i = 0; i < source.length; i++) out[i] = schema.copy(source[i]);
            return out;
        });
    }

    /**
     * Whether a class is itself a record, which is decided by it having an annotated field.
     *
     * <p>A positive rule on purpose. "Anything with a no-arg constructor" would swallow a field whose
     * type nobody meant to persist and write it out as an empty document, which round-trips as a
     * default and reads as data loss.
     */
    private static boolean isRecordClass(Class<?> type)
    {
        if (type.isPrimitive() || type.isArray() || type.isEnum()) return false;
        for (Class<?> at = type; at != null && at != Object.class; at = at.getSuperclass())
        {
            for (Field field : at.getDeclaredFields())
            {
                if (field.getAnnotation(Persist.class) != null) return true;
            }
        }
        return false;
    }

    // ======================== REFLECTION PLUMBING ========================
    private static <T> Supplier<T> factoryFor(Class<T> type)
    {
        if (type.isInterface() || Modifier.isAbstract(type.getModifiers()))
        {
            throw new IllegalArgumentException(type.getName() + " is abstract; a record has to be a"
                + " concrete class, because decoding one means constructing it");
        }

        Constructor<T> constructor;
        try
        {
            constructor = type.getDeclaredConstructor();
        }
        catch (NoSuchMethodException e)
        {
            throw new IllegalArgumentException(type.getName() + " needs a no-argument constructor:"
                + " a decoded record is built empty and then filled", e);
        }
        constructor.setAccessible(true);

        return () ->
        {
            try
            {
                return constructor.newInstance();
            }
            catch (ReflectiveOperationException e)
            {
                throw new IllegalStateException("cannot construct " + type.getName(), e);
            }
        };
    }

    private static Object read(Field field, Object holder)
    {
        try
        {
            return field.get(holder);
        }
        catch (IllegalAccessException e)
        {
            throw new IllegalStateException("cannot read " + field, e);
        }
    }

    private static void write(Field field, Object holder, Object value)
    {
        try
        {
            field.set(holder, value);
        }
        catch (IllegalAccessException e)
        {
            throw new IllegalStateException("cannot write " + field, e);
        }
    }

    /** Array-aware equality, so an untouched {@code new float[0]} is recognised as its own default. */
    private static boolean sameValue(@Nullable Object value, @Nullable Object fallback)
    {
        if (value == fallback) return true;
        if (value == null || fallback == null) return false;

        Class<?> type = value.getClass();
        if (!type.isArray() || !type.equals(fallback.getClass())) return value.equals(fallback);

        if (type == int[].class) return Arrays.equals((int[]) value, (int[]) fallback);
        if (type == long[].class) return Arrays.equals((long[]) value, (long[]) fallback);
        if (type == float[].class) return Arrays.equals((float[]) value, (float[]) fallback);
        if (type == double[].class) return Arrays.equals((double[]) value, (double[]) fallback);
        if (type == byte[].class) return Arrays.equals((byte[]) value, (byte[]) fallback);
        return Arrays.deepEquals((Object[]) value, (Object[]) fallback);
    }

    private static String capitalize(String name)
    {
        if (name.isEmpty()) return name;
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static String describeCycle(Deque<Class<?>> stack, Class<?> repeated)
    {
        StringBuilder out = new StringBuilder();
        for (Class<?> at : stack)
        {
            if (out.length() > 0) out.append(" -> ");
            out.append(at.getSimpleName());
        }
        return out.append(" -> ").append(repeated.getSimpleName()).toString();
    }
}
