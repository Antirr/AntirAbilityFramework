package me.antir.abilityframework.builtin.ability.components;

import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.BsonDocumentCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.keys.DataType;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.components.PendingAttach;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Entity-scoped structured data: every registered {@link DataType} an entity has stored under.
 * Kept separate from {@link AbilityDataComponent} (numbers) so record holders stay out of the
 * archetype the per-tick charge {@code Decay} sweep queries.
 *
 * <ul>
 * <li>For sparse state no system enumerates; a type here is invisible to archetype queries.</li>
 * <li>Persisted by registered name. Unknown names are kept verbatim and written back (unlike
 *     unknown data keys), so a disabled pack does not lose records.</li>
 * <li>Register types at module setup: a type registered after decoding began cannot claim rows
 *     already in the unresolved pile until the next load.</li>
 * </ul>
 */
public final class AbilityRecordsComponent implements Component<EntityStore>
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    public static final BuilderCodec<AbilityRecordsComponent> CODEC = BuilderCodec.builder(AbilityRecordsComponent.class, AbilityRecordsComponent::new)
            .append(new KeyedCodec<>("Records", new BsonDocumentCodec()), (AbilityRecordsComponent component, BsonDocument value, ExtraInfo extraInfo) -> component.decodeRecords(value, extraInfo), (AbilityRecordsComponent component, ExtraInfo extraInfo) -> component.encodeRecords(extraInfo))
            .documentation("Structured entity data, keyed by registered data-type name.").add()
            .build();

    private static final int[] NO_IDS = new int[0];
    private static final Object[] NO_VALUES = new Object[0];

    /** Parallel to {@link #values}. */
    private int[] typeIds = NO_IDS;
    /** The record for a single type, or a {@code List} of rows for a keyed one. */
    private Object[] values = NO_VALUES;
    private int count;

    /** Documents under names nothing has registered, exactly as read; null until one turns up. */
    @Nullable
    private BsonDocument unresolved;

    public static ComponentType<EntityStore, AbilityRecordsComponent> getComponentType() {
        return AbilityModule.get().getAbilityRecordsComponentType();
    }

    // ======================== SINGLE RECORDS ========================
    @Nullable
    public <T> T get(DataType<T> type)
    {
        requireSingle(type);
        int at = indexOf(type.id());
        return at < 0 ? null : type.type().cast(this.values[at]);
    }

    public boolean has(DataType<?> type) {
        return indexOf(type.id()) >= 0;
    }

    public <T> T ensure(DataType<T> type)
    {
        requireSingle(type);
        int at = indexOf(type.id());
        if (at >= 0) return type.type().cast(this.values[at]);

        T created = type.create();
        put(type.id(), created);
        return created;
    }

    public <T> void set(DataType<T> type, T value)
    {
        requireSingle(type);
        if (value == null) throw new IllegalArgumentException("use clear() to remove '" + type.name() + "'");
        put(type.id(), value);
    }

    // ======================== KEYED ROWS ========================
    @Nullable
    public <T> T row(DataType<T> type, @Nullable String key)
    {
        requireKeyed(type);
        if (key == null || key.isEmpty()) return null;

        List<T> rows = rowsOrNull(type);
        if (rows == null) return null;
        for (T row : rows)
        {
            if (row != null && key.equals(type.keyOf(row))) return row;
        }
        return null;
    }

    public <T> T ensureRow(DataType<T> type, String key)
    {
        requireKeyed(type);
        if (key == null || key.isEmpty())
        {
            throw new IllegalArgumentException("a row of '" + type.name() + "' needs a key; an empty"
                + " one would be handed to the next caller that asked for anything");
        }

        T existing = row(type, key);
        if (existing != null) return existing;

        List<T> rows = ensureRows(type);
        T created = type.newRow(key);
        rows.add(created);
        return created;
    }

    /** Never null. Membership is unmodifiable (keeps the key rule); the rows are live and writable in place. */
    public <T> List<T> rows(DataType<T> type)
    {
        requireKeyed(type);
        List<T> rows = rowsOrNull(type);
        return rows == null ? Collections.emptyList() : Collections.unmodifiableList(rows);
    }

    /** Allocation-free walk. */
    public <T> void forEachRow(DataType<T> type, Consumer<T> consumer)
    {
        requireKeyed(type);
        List<T> rows = rowsOrNull(type);
        if (rows == null) return;
        for (T row : rows)
        {
            if (row != null) consumer.accept(row);
        }
    }

    public <T> int rowCount(DataType<T> type)
    {
        requireKeyed(type);
        List<T> rows = rowsOrNull(type);
        return rows == null ? 0 : rows.size();
    }

    public <T> boolean removeRow(DataType<T> type, @Nullable String key)
    {
        requireKeyed(type);
        if (key == null || key.isEmpty()) return false;

        List<T> rows = rowsOrNull(type);
        if (rows == null) return false;

        for (int i = 0; i < rows.size(); i++)
        {
            T row = rows.get(i);
            if (row == null || !key.equals(type.keyOf(row))) continue;

            rows.remove(i);
            // Drop the empty table with the last row so saves do not carry an empty array.
            if (rows.isEmpty()) clear(type);
            return true;
        }
        return false;
    }

    // ======================== REMOVAL ========================
    public boolean clear(DataType<?> type)
    {
        int at = indexOf(type.id());
        if (at < 0) return false;

        dropAt(at);
        return true;
    }

    public boolean isEmpty() {
        return this.count == 0 && (this.unresolved == null || this.unresolved.isEmpty());
    }

    public int count() {
        return this.count;
    }

    // ======================== LIFETIME ========================
    /** Drops types whose lifetime is one life, in place (never a component removal). True when anything went. */
    public boolean clearOnDeath()
    {
        boolean changed = false;
        // Backwards: dropAt swaps the last entry into the hole.
        for (int i = this.count - 1; i >= 0; i--)
        {
            DataType<?> type = AbilityVocabulary.dataType(this.typeIds[i]);
            // An unregistered type is left alone.
            if (type == null || !type.isClearedOnDeath()) continue;

            dropAt(i);
            changed = true;
        }
        return changed;
    }

    // ======================== SLOTS ========================
    private int indexOf(int typeId)
    {
        for (int i = 0; i < this.count; i++)
        {
            if (this.typeIds[i] == typeId) return i;
        }
        return -1;
    }

    private void put(int typeId, Object value)
    {
        int at = indexOf(typeId);
        if (at >= 0)
        {
            this.values[at] = value;
            return;
        }

        if (this.count == this.typeIds.length)
        {
            int capacity = this.count == 0 ? 4 : this.count * 2;
            this.typeIds = Arrays.copyOf(this.typeIds, capacity);
            this.values = Arrays.copyOf(this.values, capacity);
        }
        this.typeIds[this.count] = typeId;
        this.values[this.count] = value;
        this.count++;
    }

    private void dropAt(int index)
    {
        int last = --this.count;
        this.typeIds[index] = this.typeIds[last];
        this.values[index] = this.values[last];
        this.values[last] = null;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private <T> List<T> rowsOrNull(DataType<T> type)
    {
        int at = indexOf(type.id());
        return at < 0 ? null : (List<T>) this.values[at];
    }

    @SuppressWarnings("unchecked")
    private <T> List<T> ensureRows(DataType<T> type)
    {
        int at = indexOf(type.id());
        if (at >= 0) return (List<T>) this.values[at];

        List<T> rows = new ArrayList<>(4);
        put(type.id(), rows);
        return rows;
    }

    private static void requireSingle(DataType<?> type)
    {
        if (type.isKeyed())
        {
            throw new IllegalStateException("data type '" + type.name() + "' is keyed; ask for a row"
                + " rather than for the whole table");
        }
    }

    private static void requireKeyed(DataType<?> type)
    {
        if (!type.isKeyed())
        {
            throw new IllegalStateException("data type '" + type.name() + "' holds one record, not rows");
        }
    }

    // ======================== PERSISTENCE ========================
    /** Null rather than an empty document, so session-only holders write no {@code Records} key. */
    @Nullable
    private BsonDocument encodeRecords(ExtraInfo extraInfo)
    {
        BsonDocument out = new BsonDocument();
        for (int i = 0; i < this.count; i++)
        {
            DataType<?> type = AbilityVocabulary.dataType(this.typeIds[i]);
            if (type == null || !type.isSaved()) continue;

            BsonValue encoded = encodeSlot(type, this.values[i], extraInfo);
            if (encoded != null) out.put(type.name(), encoded);
        }

        if (this.unresolved != null)
        {
            for (Map.Entry<String, BsonValue> entry : this.unresolved.entrySet())
            {
                // Never over a live one: a since-claimed name belongs to its claimant.
                if (!out.containsKey(entry.getKey())) out.put(entry.getKey(), entry.getValue());
            }
        }
        return out.isEmpty() ? null : out;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private static BsonValue encodeSlot(DataType<?> type, Object value, ExtraInfo extraInfo)
    {
        BuilderCodec<Object> codec = (BuilderCodec<Object>) type.codec();
        if (!type.isKeyed()) return codec.encode(value, extraInfo);

        List<Object> rows = (List<Object>) value;
        if (rows.isEmpty()) return null;

        BsonArray array = new BsonArray(rows.size());
        for (Object row : rows)
        {
            if (row != null) array.add(codec.encode(row, extraInfo));
        }
        return array;
    }

    private void decodeRecords(@Nullable BsonDocument document, ExtraInfo extraInfo)
    {
        this.typeIds = NO_IDS;
        this.values = NO_VALUES;
        this.count = 0;
        this.unresolved = null;
        if (document == null || document.isEmpty()) return;

        AbilityVocabulary.markRecordsDecoded();
        for (Map.Entry<String, BsonValue> entry : document.entrySet())
        {
            DataType<?> type = AbilityVocabulary.dataType(entry.getKey());
            if (type == null)
            {
                keepUnresolved(entry.getKey(), entry.getValue());
                continue;
            }

            try
            {
                decodeSlot(type, entry.getValue(), extraInfo);
            }
            catch (RuntimeException e)
            {
                // Shape changed under an existing save: keep the document so the value stays recoverable.
                LOGGER.atWarning().withCause(e).log("record '%s' did not decode into %s; kept as"
                    + " written so nothing is lost", entry.getKey(), type.type().getSimpleName());
                keepUnresolved(entry.getKey(), entry.getValue());
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void decodeSlot(DataType<?> type, BsonValue value, ExtraInfo extraInfo)
    {
        BuilderCodec<Object> codec = (BuilderCodec<Object>) type.codec();
        if (!type.isKeyed())
        {
            put(type.id(), codec.decode(value, extraInfo));
            return;
        }

        BsonArray array = value.asArray();
        List<Object> rows = new ArrayList<>(array.size());
        for (BsonValue element : array) rows.add(codec.decode(element, extraInfo));
        if (!rows.isEmpty()) put(type.id(), rows);
    }

    private void keepUnresolved(String name, BsonValue value)
    {
        if (this.unresolved == null) this.unresolved = new BsonDocument();
        this.unresolved.put(name, value);
    }

    @SuppressWarnings("unchecked")
    @Override
    public Component<EntityStore> clone()
    {
        AbilityRecordsComponent copy = new AbilityRecordsComponent();
        copy.count = this.count;
        copy.typeIds = Arrays.copyOf(this.typeIds, this.count);
        copy.values = new Object[this.count];

        for (int i = 0; i < this.count; i++)
        {
            DataType<Object> type = (DataType<Object>) AbilityVocabulary.dataType(this.typeIds[i]);
            Object value = this.values[i];
            if (type == null)
            {
                copy.values[i] = value;
                continue;
            }

            // Deep copy: rows are mutable and must not be shared between entities.
            if (!type.isKeyed())
            {
                copy.values[i] = type.copy(value);
                continue;
            }

            List<Object> source = (List<Object>) value;
            List<Object> rows = new ArrayList<>(source.size());
            for (Object row : source) rows.add(type.copy(row));
            copy.values[i] = rows;
        }

        if (this.unresolved != null) copy.unresolved = this.unresolved.clone();
        return copy;
    }
}
