package me.antir.abilityframework.builtin.ability3.component;

import me.antir.abilityframework.builtin.ability3.codec.SchemaVersions;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2DoubleMap;
import it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2DoubleMap;
import it.unimi.dsi.fastutil.objects.Object2DoubleOpenHashMap;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.data.data.DataExtensions;
import me.antir.abilityframework.builtin.ability3.data.data.DataExtensionsCodec;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.data.IDataExtension;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The one runtime blackboard for ability entities (design: [[aaf_ability_refs]]), collapsing the old
 * DataStore + AbilityVars split. A per-entity component carrying four axes, all keyed by an interned
 * {@link DataKeys} index (a dense {@code int}) so every read/write is an allocation-free primitive-map
 * lookup with no string hashing on the hot path:
 *
 * <ul>
 *   <li><b>numbers</b> — doubles: cooldowns, modes, accumulators (persisted).</li>
 *   <li><b>ints</b> — longs: exact counters / bitmasks (persisted).</li>
 *   <li><b>flags</b> — booleans as index presence: ability modes / "is X active" (persisted).</li>
 *   <li><b>entities</b> — named live entity references (transient): LastHit, spawned constructs, grab
 *       target. Held as UUIDs, resolved lazily and self-pruned; not meant to outlive a session.</li>
 *   <li><b>extensions</b> — typed structured data (persisted): {@link IDataExtension} classes whose
 *       TYPE registers once ({@link DataExtensions}, e.g. {@code "Taming"} → {@code TameData}) but
 *       which attach dynamically PER INSTANCE under {@code "<abilityId|roleId>=<typeKey>"} — each
 *       ability/role gets its own directly-addressed data object, and a special ability can attach
 *       extra types under its id for bespoke progression. The {@code IItemExtension}/
 *       {@code IDamageMetadata} pattern for entity data — reach for one when a feature outgrows
 *       scalars.</li>
 * </ul>
 *
 * <p>Writes default to the caster but the component may sit on any entity, so combat/target-filters/
 * barrier immunity read cross-entity through {@link #read} (numeric) or {@link #hasFlag} (boolean),
 * each taking an already-interned index. Persistence stores <b>spellings</b>, never indices (indices
 * are per-process — see {@link DataKeys}); the codec re-interns on load.
 */
public class AbilityData implements Component<EntityStore>
{
    public static final BuilderCodec<AbilityData> CODEC = BuilderCodec.builder(AbilityData.class, AbilityData::new)
        // Min stays 0 forever — pre-versioning saves have no Version key (SchemaVersions).
        .versioned()
        .codecVersion(SchemaVersions.DATA_MIN, SchemaVersions.DATA_CURRENT)
        .append(new KeyedCodec<>("Numbers", new MapCodec<>(Codec.DOUBLE, LinkedHashMap::new)), (d, v) -> d.loadNumbers(v), AbilityData::saveNumbers).add()
        .append(new KeyedCodec<>("Ints", new MapCodec<>(Codec.LONG, LinkedHashMap::new)), (d, v) -> d.loadInts(v), AbilityData::saveInts).add()
        .append(new KeyedCodec<>("Flags", Codec.STRING_ARRAY), (d, v) -> d.loadFlags(v), AbilityData::saveFlags).add()
        .append(new KeyedCodec<>("Extensions", DataExtensionsCodec.INSTANCE),
            (d, v) -> d.extensions = v, d -> d.extensions == null || d.extensions.isEmpty() ? null : d.extensions).add()
        .build();

    private Int2DoubleMap numbers = new Int2DoubleOpenHashMap();
    private Int2LongMap ints = new Int2LongOpenHashMap();
    private IntSet flags = new IntOpenHashSet();

    /**
     * Typed extension instances keyed by {@code "<id>=<typeKey>"} ({@link DataExtensions#keyFor}).
     * String-keyed, not interned: the map is tiny, fetches compose the key through the registry,
     * and persistence needs it verbatim anyway. PERSISTED. Lazy — most entities carry none.
     */
    private Map<String, IDataExtension> extensions;

    /**
     * Named ENTITY references keyed by interned index to an ordered list (a name is equally a single
     * ref — replace — or a group — append). Held as UUIDs and resolved lazily through
     * {@code getRefFromUUID}, pruning any that no longer resolve or have lapsed, so a stored ref
     * self-cleans and never dangles. TRANSIENT — not in the codec.
     */
    private Int2ObjectMap<List<RefEntry>> entities;

    private static final class RefEntry
    {
        String uuid;
        /** World tick after which the entry lapses; 0 = no expiry. */
        long expiry;
        /** Resolved reference, cached across reads while it stays valid. */
        Ref<EntityStore> cached;
        /** Optional per-entity payload (e.g. a summon's mastery/xp); forward-ready, null for plain refs. */
        Object2DoubleMap<String> payload;
    }

    public static ComponentType<EntityStore, AbilityData> getComponentType() {
        return AbilitiesModule.abilityDataType();
    }

    /** Seeds a store from an authored {@code name -> value} map (construct spawn seeding). */
    public static AbilityData of(Map<String, Double> initial)
    {
        AbilityData store = new AbilityData();
        for (Map.Entry<String, Double> entry : initial.entrySet())
            store.numbers.put(DataKeys.intern(entry.getKey()), entry.getValue().doubleValue());
        return store;
    }

    // ---- cross-entity reads (already-interned index) ---------------------

    /**
     * Reads a number off any entity's store in one allocation-free call — the cross-entity read used
     * by combat, target filters and barrier immunity. Returns {@code fallback} when the entity is gone
     * or carries no store/key.
     */
    public static double read(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> target, int key, double fallback)
    {
        if (target == null || !target.isValid()) return fallback;
        AbilityData store = accessor.getComponent(target, getComponentType());
        return store != null ? store.getNumber(key, fallback) : fallback;
    }

    /** Cross-entity boolean-flag test in one allocation-free call (index present = true). */
    public static boolean hasFlag(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> target, int key)
    {
        if (target == null || !target.isValid()) return false;
        AbilityData store = accessor.getComponent(target, getComponentType());
        return store != null && store.flags.contains(key);
    }

    /**
     * "Is this mode on" — the axis-bridging truth test: the flag is set OR the number is &ge; 1. Flags
     * and numbers are separate axes here (they shared one map in the old DataStore), so a key an ability
     * authors with {@code SetFlag} lands in one and a key it authors with {@code SetData 1} lands in the
     * other; a reader that only wants "active?" should not care which. Used by filters/immunity/mode
     * gates so {@code RequireData}/{@code Flag} match a mode written either way.
     */
    public boolean isActive(int key)
    {
        return flags.contains(key) || numbers.getOrDefault(key, 0.0) >= 1.0;
    }

    /** Cross-entity {@link #isActive} in one allocation-free call. */
    public static boolean isActive(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> target, int key)
    {
        if (target == null || !target.isValid()) return false;
        AbilityData store = accessor.getComponent(target, getComponentType());
        return store != null && store.isActive(key);
    }

    // ---- numbers ---------------------------------------------------------
    public double getNumber(int key, double fallback) {
        return numbers.getOrDefault(key, fallback);
    }

    public void setNumber(int key, double value) {
        numbers.put(key, value);
    }

    public void addNumber(int key, double delta) {
        numbers.put(key, numbers.getOrDefault(key, 0.0) + delta);
    }

    public void removeNumber(int key) {
        numbers.remove(key);
    }

    // ---- ints ------------------------------------------------------------
    public long getInt(int key, long fallback) {
        return ints.getOrDefault(key, fallback);
    }

    public void setInt(int key, long value) {
        ints.put(key, value);
    }

    public void addInt(int key, long delta) {
        ints.put(key, ints.getOrDefault(key, 0L) + delta);
    }

    public void removeInt(int key) {
        ints.remove(key);
    }

    // ---- flags -----------------------------------------------------------
    public boolean hasFlag(int key) {
        return flags.contains(key);
    }

    public void setFlag(int key) {
        flags.add(key);
    }

    public void clearFlag(int key) {
        flags.remove(key);
    }

    // ---- extensions (typed structured data) --------------------------------
    /**
     * The instance of {@code type} attached under {@code id} (an ability/role id; {@code ""} for a
     * singleton), or null if absent — absence IS state, e.g. "this summonable was never tamed".
     */
    public <T extends IDataExtension> T getExtension(String id, Class<T> type)
    {
        if (extensions == null) return null;
        return type.cast(extensions.get(DataExtensions.keyFor(type, id)));
    }

    /** The instance of {@code type} under {@code id}, created via its registered factory if absent. */
    public <T extends IDataExtension> T ensureExtension(String id, Class<T> type)
    {
        T existing = getExtension(id, type);
        if (existing != null) return existing;
        if (extensions == null) extensions = new LinkedHashMap<>(2);
        T created = type.cast(DataExtensions.create(type));
        extensions.put(DataExtensions.keyFor(type, id), created);
        return created;
    }

    /** @return true if an instance of {@code type} was attached under {@code id} and is now dropped. */
    public boolean removeExtension(String id, Class<? extends IDataExtension> type)
    {
        return extensions != null && extensions.remove(DataExtensions.keyFor(type, id)) != null;
    }

    /** Whether ANY instance of {@code type} is attached — the cheap bail for event-driven readers. */
    public boolean hasExtension(Class<? extends IDataExtension> type)
    {
        if (extensions == null) return false;
        for (String key : extensions.keySet())
            if (DataExtensions.isInstanceKey(key, type)) return true;
        return false;
    }

    /** Visits every attached instance of {@code type}: (id, instance). Enumeration/UI path. */
    public <T extends IDataExtension> void forEachExtension(Class<T> type, BiConsumer<String, T> consumer)
    {
        if (extensions == null) return;
        for (Map.Entry<String, IDataExtension> entry : extensions.entrySet())
            if (DataExtensions.isInstanceKey(entry.getKey(), type))
                consumer.accept(DataExtensions.idOf(entry.getKey(), type), type.cast(entry.getValue()));
    }

    /** Cross-entity extension read in one call; null when the entity is gone or carries no store/instance. */
    public static <T extends IDataExtension> T getExtension(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> target,
                                                            String id, Class<T> type)
    {
        if (target == null || !target.isValid()) return null;
        AbilityData store = accessor.getComponent(target, getComponentType());
        return store != null ? store.getExtension(id, type) : null;
    }

    // ---- entity references (transient) -----------------------------------
    /** Replace the ref slot with a single reference. */
    public void setRef(int key, UUID uuid, long expiry)
    {
        if (entities == null) entities = new Int2ObjectOpenHashMap<>(2);
        List<RefEntry> list = new ArrayList<>(1);
        list.add(refEntry(uuid, expiry));
        entities.put(key, list);
    }

    /** Append a reference to the ref slot (a group member). */
    public void addRef(int key, UUID uuid, long expiry)
    {
        if (entities == null) entities = new Int2ObjectOpenHashMap<>(2);
        entities.computeIfAbsent(key, k -> new ArrayList<>()).add(refEntry(uuid, expiry));
    }

    /** Forget the whole ref slot. */
    public void clearRefs(int key)
    {
        if (entities != null) entities.remove(key);
    }

    /** The first still-live reference under {@code key}, pruning dead/lapsed entries; null if none. */
    public Ref<EntityStore> firstRef(Store<EntityStore> store, int key, long tick)
    {
        List<RefEntry> list = entities != null ? entities.get(key) : null;
        if (list == null) return null;
        Iterator<RefEntry> it = list.iterator();
        while (it.hasNext())
        {
            Ref<EntityStore> ref = resolveRef(store, it.next(), tick);
            if (ref == null) { it.remove(); continue; }
            return ref;
        }
        if (list.isEmpty()) entities.remove(key);
        return null;
    }

    /**
     * Read-only membership test — is {@code target} one of the live references under {@code key}? Unlike
     * {@link #firstRef}/{@link #forEachRef} it does NOT prune (no structural mutation) and iterates by
     * index, so it is safe to call cross-entity from another entity's tick (e.g. a controlled construct
     * asking whether its owner still holds it). {@link Ref} has no {@code equals}, so identity is a live
     * same-store/same-index match.
     */
    public boolean containsRef(Store<EntityStore> store, int key, long tick, Ref<EntityStore> target)
    {
        if (target == null || !target.isValid() || entities == null) return false;
        List<RefEntry> list = entities.get(key);
        if (list == null) return false;
        for (int i = 0; i < list.size(); i++)
        {
            Ref<EntityStore> ref = resolveRef(store, list.get(i), tick);
            if (ref != null && ref.getStore() == target.getStore() && ref.getIndex() == target.getIndex())
                return true;
        }
        return false;
    }

    /**
     * Visits every still-live reference under EVERY key (a ref stored under several keys is
     * visited once per key — callers needing distinct entities de-dupe), pruning dead/lapsed
     * entries as it goes. For whole-ledger sweeps like "signal all my spawned constructs".
     */
    public void forEachRefAllKeys(Store<EntityStore> store, long tick, Consumer<Ref<EntityStore>> consumer)
    {
        if (entities == null || entities.isEmpty()) return;
        var keyIterator = entities.int2ObjectEntrySet().iterator();
        while (keyIterator.hasNext())
        {
            List<RefEntry> list = keyIterator.next().getValue();
            Iterator<RefEntry> it = list.iterator();
            while (it.hasNext())
            {
                Ref<EntityStore> ref = resolveRef(store, it.next(), tick);
                if (ref == null) { it.remove(); continue; }
                consumer.accept(ref);
            }
            if (list.isEmpty()) keyIterator.remove();
        }
    }

    /** Visits every still-live reference under {@code key}, pruning dead/lapsed entries. */
    public void forEachRef(Store<EntityStore> store, int key, long tick, Consumer<Ref<EntityStore>> consumer)
    {
        List<RefEntry> list = entities != null ? entities.get(key) : null;
        if (list == null) return;
        Iterator<RefEntry> it = list.iterator();
        while (it.hasNext())
        {
            Ref<EntityStore> ref = resolveRef(store, it.next(), tick);
            if (ref == null) { it.remove(); continue; }
            consumer.accept(ref);
        }
        if (list.isEmpty()) entities.remove(key);
    }

    private static RefEntry refEntry(UUID uuid, long expiry)
    {
        RefEntry e = new RefEntry();
        e.uuid = uuid.toString();
        e.expiry = expiry;
        return e;
    }

    private static Ref<EntityStore> resolveRef(Store<EntityStore> store, RefEntry e, long tick)
    {
        if (e.expiry > 0 && tick > e.expiry) return null;
        if (e.cached != null && e.cached.isValid()) return e.cached;
        UUID uuid;
        try { uuid = UUID.fromString(e.uuid); }
        catch (IllegalArgumentException ex) { return null; }
        Ref<EntityStore> ref = store.getExternalData().getRefFromUUID(uuid);
        if (ref != null && ref.isValid()) { e.cached = ref; return ref; }
        return null;
    }

    // ---- codec load/save (spelling <-> interned index) -------------------
    private void loadNumbers(Map<String, Double> persisted)
    {
        numbers = new Int2DoubleOpenHashMap(Math.max(2, persisted.size()));
        for (Map.Entry<String, Double> entry : persisted.entrySet())
            numbers.put(DataKeys.intern(entry.getKey()), entry.getValue().doubleValue());
    }

    private Map<String, Double> saveNumbers()
    {
        if (numbers.isEmpty()) return null;
        Map<String, Double> out = new LinkedHashMap<>(numbers.size());
        for (Int2DoubleMap.Entry entry : numbers.int2DoubleEntrySet())
        {
            String spelling = DataKeys.spelling(entry.getIntKey());
            if (spelling != null) out.put(spelling, entry.getDoubleValue());
        }
        return out.isEmpty() ? null : out;
    }

    private void loadInts(Map<String, Long> persisted)
    {
        ints = new Int2LongOpenHashMap(Math.max(2, persisted.size()));
        for (Map.Entry<String, Long> entry : persisted.entrySet())
            ints.put(DataKeys.intern(entry.getKey()), entry.getValue().longValue());
    }

    private Map<String, Long> saveInts()
    {
        if (ints.isEmpty()) return null;
        Map<String, Long> out = new LinkedHashMap<>(ints.size());
        for (Int2LongMap.Entry entry : ints.int2LongEntrySet())
        {
            String spelling = DataKeys.spelling(entry.getIntKey());
            if (spelling != null) out.put(spelling, entry.getLongValue());
        }
        return out.isEmpty() ? null : out;
    }

    private void loadFlags(String[] persisted)
    {
        flags = new IntOpenHashSet(Math.max(2, persisted.length));
        for (String spelling : persisted) flags.add(DataKeys.intern(spelling));
    }

    private String[] saveFlags()
    {
        if (flags.isEmpty()) return null;
        List<String> out = new ArrayList<>(flags.size());
        for (int key : flags)
        {
            String spelling = DataKeys.spelling(key);
            if (spelling != null) out.add(spelling);
        }
        return out.isEmpty() ? null : out.toArray(new String[0]);
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityData copy = new AbilityData();
        copy.numbers = new Int2DoubleOpenHashMap(numbers);
        copy.ints = new Int2LongOpenHashMap(ints);
        copy.flags = new IntOpenHashSet(flags);
        if (extensions != null)
        {
            copy.extensions = new LinkedHashMap<>(extensions.size());
            for (Map.Entry<String, IDataExtension> entry : extensions.entrySet())
                copy.extensions.put(entry.getKey(), entry.getValue().copy());
        }
        if (entities != null)
        {
            copy.entities = new Int2ObjectOpenHashMap<>(entities.size());
            for (Int2ObjectMap.Entry<List<RefEntry>> entry : entities.int2ObjectEntrySet())
            {
                List<RefEntry> list = new ArrayList<>(entry.getValue().size());
                for (RefEntry e : entry.getValue())
                {
                    RefEntry c = refEntry(UUID.fromString(e.uuid), e.expiry);
                    if (e.payload != null) c.payload = new Object2DoubleOpenHashMap<>(e.payload);
                    list.add(c);
                }
                copy.entities.put(entry.getIntKey(), list);
            }
        }
        return copy;
    }
}
