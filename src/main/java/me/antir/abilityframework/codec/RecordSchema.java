package me.antir.abilityframework.codec;

import com.hypixel.hytale.codec.builder.BuilderCodec;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Everything derived from one {@link Persist}-annotated class: how to build one, how to serialize
 * one, and how to copy one.
 *
 * <p>The three always travel together and that is the point. A hand-written record is three
 * independent lists of the same fields — a codec, a {@code clone}, and a constructor — and the way
 * they fail is that somebody adds a field to two of them. Deriving all three from the declaration
 * makes that impossible rather than merely unlikely.
 *
 * <p>Built by {@link RecordCodecs#of(Class)} and cached there; nothing else constructs one.
 */
public final class RecordSchema<T>
{
    /**
     * One persisted field, with what a copy has to do to it.
     *
     * <p>{@code copy} is null for anything immutable — a primitive, a String, an enum, a UUID — where
     * sharing the reference between the original and the copy is not just safe but correct. It is
     * non-null exactly where sharing would alias: arrays and nested records.
     */
    static final class Slot
    {
        final Field field;
        final String key;
        @Nullable
        final UnaryOperator<Object> copy;

        Slot(Field field, String key, @Nullable UnaryOperator<Object> copy)
        {
            this.field = field;
            this.key = key;
            this.copy = copy;
        }
    }

    private final Class<T> type;
    private final Supplier<T> factory;
    private final BuilderCodec<T> codec;
    private final Slot[] slots;

    RecordSchema(Class<T> type, Supplier<T> factory, BuilderCodec<T> codec, Slot[] slots)
    {
        this.type = type;
        this.factory = factory;
        this.codec = codec;
        this.slots = slots;
    }

    public Class<T> type() {
        return this.type;
    }

    /** The derived codec — the same thing a hand-written {@code CODEC} constant would have been. */
    public BuilderCodec<T> codec() {
        return this.codec;
    }

    public int fieldCount() {
        return this.slots.length;
    }

    /** The document keys, in declaration order. What a diagnostic prints. */
    public String[] fieldKeys()
    {
        String[] keys = new String[this.slots.length];
        for (int i = 0; i < this.slots.length; i++) keys[i] = this.slots[i].key;
        return keys;
    }

    public T create() {
        return this.factory.get();
    }

    /**
     * A deep copy across the persisted schema, and a fresh default for everything outside it.
     *
     * <p>Unannotated fields are deliberately NOT carried over. A field left out of the schema is one
     * whose value describes this instance's session — a cached row index, a resolved ref — and
     * carrying it into a copy that is about to be handed to a different entity is how that kind of
     * cache turns into a bug. A copy is a fresh instance wearing the saved state, exactly what a
     * reload would produce.
     */
    @Nullable
    public T copy(@Nullable T source)
    {
        if (source == null) return null;

        T out = this.factory.get();
        try
        {
            for (Slot slot : this.slots)
            {
                Object value = slot.field.get(source);
                slot.field.set(out, slot.copy == null || value == null ? value : slot.copy.apply(value));
            }
        }
        catch (IllegalAccessException e)
        {
            throw new IllegalStateException("cannot copy " + this.type.getName(), e);
        }
        return out;
    }

    @Override
    public String toString() {
        return "RecordSchema{" + this.type.getSimpleName() + "," + this.slots.length + " fields}";
    }
}
