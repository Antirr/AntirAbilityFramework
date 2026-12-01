package me.antir.abilityframework.builtin.ability.data.keys;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.codec.Persist;
import me.antir.abilityframework.codec.RecordCodecs;
import me.antir.abilityframework.codec.RecordSchema;

import javax.annotation.Nullable;
import java.util.function.Function;

/**
 * A registered slot for structured entity data: the record-shaped counterpart to {@link DataKey}.
 * Numbers stay keys; anything else (relationships, orders, names) lives here in a
 * {@link Persist}-annotated class whose codec and deep copy are derived.
 *
 * <ul>
 * <li>Single: one record per entity. Keyed: a table of rows, each carrying its own string key.</li>
 * <li>Lifetime reuses {@link DataKey.Lifetime}; the same death sweep serves both.</li>
 * </ul>
 */
public final class DataType<T>
{
    public static final DataType<?>[] EMPTY_ARRAY = new DataType[0];

    private final int id;
    private final String name;
    private final RecordSchema<T> schema;
    private final DataKey.Lifetime lifetime;

    /** The row's own identity, for a keyed type. Null means this type is a single record. */
    @Nullable
    private final Function<T, String> keyOf;
    /** Builds a row already carrying its key. Non-null exactly when {@link #keyOf} is. */
    @Nullable
    private final Function<String, T> rowFactory;

    /** Public only for {@code AbilityVocabulary}, which owns the id space. Nothing else should build one. */
    public DataType(int id, String name, Class<T> type, DataKey.Lifetime lifetime,
                    @Nullable Function<T, String> keyOf, @Nullable Function<String, T> rowFactory)
    {
        if ((keyOf == null) != (rowFactory == null))
        {
            throw new IllegalArgumentException("data type '" + name + "' is half keyed: a keyed type"
                + " needs both the key of a row and a way to build one carrying that key");
        }

        this.id = id;
        this.name = name;
        this.schema = RecordCodecs.of(type);
        this.lifetime = lifetime != null ? lifetime : DataKey.Lifetime.PERSISTENT;
        this.keyOf = keyOf;
        this.rowFactory = rowFactory;
    }

    public int id() {
        return this.id;
    }

    public String name() {
        return this.name;
    }

    public Class<T> type() {
        return this.schema.type();
    }

    public RecordSchema<T> schema() {
        return this.schema;
    }

    public BuilderCodec<T> codec() {
        return this.schema.codec();
    }

    public DataKey.Lifetime lifetime() {
        return this.lifetime;
    }

    /** Whether {@code AbilityRecordsComponent}'s codec writes this type out at all. */
    public boolean isSaved() {
        return this.lifetime.saved();
    }

    /** Whether the death sweep drops it. */
    public boolean isClearedOnDeath() {
        return this.lifetime.clearedOnDeath();
    }

    /** Whether this type holds a table of rows rather than one record. */
    public boolean isKeyed() {
        return this.keyOf != null;
    }

    public T create() {
        return this.schema.create();
    }

    @Nullable
    public T copy(@Nullable T value) {
        return this.schema.copy(value);
    }

    /** A row's identity; empty (unaddressable) when its key field was never filled. */
    public String keyOf(T row)
    {
        if (this.keyOf == null) throw new IllegalStateException("data type '" + this.name + "' is not keyed");
        String key = this.keyOf.apply(row);
        return key != null ? key : "";
    }

    public T newRow(String key)
    {
        if (this.rowFactory == null) throw new IllegalStateException("data type '" + this.name + "' is not keyed");
        return this.rowFactory.apply(key);
    }

    @Override
    public String toString() {
        return this.name + "(" + this.schema.type().getSimpleName() + (this.keyOf != null ? ",keyed/" : ",single/") + this.lifetime + ")";
    }
}
