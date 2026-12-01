package me.antir.abilityframework.builtin.attributes.components;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2DoubleMap;
import it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.attributes.AttributesModule;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.AttributeBreakdown;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.attributes.data.clamp.IAttributeBound;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier.ModifierOp;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;
import me.antir.abilityframework.builtin.attributes.api.events.AttributeChangedEvent;
import me.antir.abilityframework.builtin.attributes.network.AttributeNetworkUpdate;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ECS component storing all per-entity attribute runtime state.
 * Parallel to Hytale's {@code EntityStatMap}.
 *
 * <p>Attributes are stored in a dense {@code EntityAttributeValue[]} indexed by the integer
 * index assigned by {@link com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap}.
 * All public mutation methods take {@code int typeIndex} for O(1) array access with no
 * string hashing. Use {@link EntityAttributeType#getIndex(String)} once at startup to
 * resolve names to indices (see {@link EntityAttributeType} javadoc for the pattern).
 *
 * <p>This component is <b>pure data</b>. Mutation methods apply the change, recalculate,
 * track a network update, and return the value <em>before</em> the change. Event firing and
 * output propagation are the caller's responsibility (see
 * {@link AttributeService}).
 *
 * <h3>Network sync</h3>
 * {@link #getSelfUpdates()} / {@link #getOtherUpdates()} are {@link Int2ObjectMap}s keyed by
 * type index. Clear with {@link #clearUpdates()}. Use {@link #createInitUpdates()} on join.
 */
public class EntityAttributeMap implements Component<EntityStore>
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    public static final BuilderCodec<EntityAttributeMap> CODEC;
    public static final ModifierOp[] DEFAULT_CALCULATION_ORDER = { ModifierOp.ADDITIVE, ModifierOp.MULTIPLICATIVE, ModifierOp.OVERRIDE };

    @Nonnull private EntityAttributeValue[] values = EntityAttributeValue.EMPTY_ARRAY;
    @Nullable private Map<String, EntityAttributeValue> unknown;
    private ModifierOp[] calculationOrder = DEFAULT_CALCULATION_ORDER;

    // Transient — not persisted
    private final Int2ObjectOpenHashMap<List<AttributeNetworkUpdate>> selfUpdates  = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<List<AttributeNetworkUpdate>> otherUpdates = new Int2ObjectOpenHashMap<>();
    private boolean selfNetworkOutdated;
    private boolean networkOutdated;

    /**
     * Per-tick deferred-change record: type index → effective value <em>before</em> the first
     * change this tick. Populated synchronously by every mutation method (see
     * {@link #recordChange}); drained by the per-tick change system which fires
     * {@link AttributeChangedEvent}, then cleared by the clear system.
     * This is what makes event dispatch independent of {@link AttributeService}.
     */
    private final Int2DoubleOpenHashMap pendingChangeOld = new Int2DoubleOpenHashMap();

    public static ComponentType<EntityStore, EntityAttributeMap> getComponentType() {
        return AttributesModule.get().getEntityAttributeMapComponentType();
    }

    @Nullable
    public EntityAttributeValue get(int typeIndex) {
        return (typeIndex >= 0 && typeIndex < values.length) ? values[typeIndex] : null;
    }

    /** @deprecated Prefer {@link #get(int)} for O(1) access. */
    @Deprecated
    @Nullable
    public EntityAttributeValue get(@Nonnull String typeId) {
        return get(EntityAttributeType.getIndex(typeId));
    }

    // ── Reads ─────────────────────────────────────────────────────────────────
    public double getValue(int typeIndex)
    {
        EntityAttributeValue attr = get(typeIndex);
        return attr != null ? attr.getValue() : 0.0;
    }

    public double getBase(int typeIndex)
    {
        EntityAttributeValue attr = get(typeIndex);
        return attr != null ? attr.getBase() : 0.0;
    }

    // ── Modifier operations ───────────────────────────────────────────────────
    /**
     * Adds or replaces a modifier, recalculates, and enqueues a network update.
     *
     * @return the current value <em>before</em> this change, or {@code 0} if index is unknown
     */
    public double putModifier(int typeIndex, @Nonnull String key, @Nonnull AttributeModifier modifier)
    {
        EntityAttributeValue attr = get(typeIndex);
        if (attr == null) { LOGGER.atWarning().log("putModifier: no attribute at index " + typeIndex); return 0.0; }
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        double oldValue = attr.getValue();
        attr.putModifier(key, modifier);
        recalcInternal(attr);
        double newValue = attr.getValue();
        enqueue(typeIndex, AttributeNetworkUpdate.putModifier(typeIndex, key, modifier), oldValue, newValue, type);
        return oldValue;
    }

    /**
     * Removes a modifier, recalculates, and enqueues a network update.
     *
     * @return the current value <em>before</em> this change, or {@code 0} if index is unknown
     */
    public double removeModifier(int typeIndex, @Nonnull String key)
    {
        EntityAttributeValue attr = get(typeIndex);
        if (attr == null) return 0.0;
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        double oldValue = attr.getValue();
        attr.removeModifier(key);
        recalcInternal(attr);
        double newValue = attr.getValue();
        enqueue(typeIndex, AttributeNetworkUpdate.removeModifier(typeIndex, key), oldValue, newValue, type);
        return oldValue;
    }

    /**
     * Clears all modifiers for a single attribute, recalculates, and enqueues a network update.
     *
     * @return the current value <em>before</em> this change, or {@code 0} if index is unknown
     */
    public double clearModifiers(int typeIndex)
    {
        EntityAttributeValue attr = get(typeIndex);
        if (attr == null) return 0.0;
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        double oldValue = attr.getValue();
        attr.clearModifiers();
        recalcInternal(attr);
        double newValue = attr.getValue();
        enqueue(typeIndex, AttributeNetworkUpdate.init(typeIndex, newValue, attr.getModifiers()), oldValue, newValue, type);
        return oldValue;
    }

    /**
     * Clears only the modifiers declaring {@code persistence} on a single attribute, recalculates,
     * and enqueues a network update.
     *
     * @return the current value <em>before</em> this change, or {@code 0} if index is unknown or
     *         nothing matched
     */
    public double clearModifiers(int typeIndex, @Nonnull AttributeModifier.PersistenceType persistence)
    {
        EntityAttributeValue attr = get(typeIndex);
        if (attr == null) return 0.0;
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        double oldValue = attr.getValue();
        if (!attr.clearModifiers(persistence)) return oldValue;
        recalcInternal(attr);
        double newValue = attr.getValue();
        enqueue(typeIndex, AttributeNetworkUpdate.init(typeIndex, newValue, attr.getModifiers()), oldValue, newValue, type);
        return oldValue;
    }

    /**
     * Clears all modifiers on every attribute, recalculates each, and enqueues network updates.
     *
     * <p>Indiscriminate — this drops persistent grants (traits, titles, archetypes, equipment) along
     * with temporary buffs, and nothing re-applies them. For a death wipe use
     * {@link #clearAllModifiers(AttributeModifier.PersistenceType)} with
     * {@link AttributeModifier.PersistenceType#CLEAR}; reserve this for a genuine full reset
     * (character wipe, debug).
     */
    public void clearAllModifiers()
    {
        for (int i = 0; i < values.length; i++)
            if (values[i] != null) clearModifiers(i);
    }

    /**
     * Clears only the modifiers declaring {@code persistence} across every attribute.
     */
    public void clearAllModifiers(@Nonnull AttributeModifier.PersistenceType persistence)
    {
        for (int i = 0; i < values.length; i++)
            if (values[i] != null) clearModifiers(i, persistence);
    }

    // ── Clamp operations ──────────────────────────────────────────────────────
    /**
     * Returns the effective clamp for the attribute at {@code typeIndex} — the per-entity
     * override if one is set, otherwise the type-level clamp. Returns {@code null} if no
     * clamp is active or the index is unknown.
     */
    /**
     * Returns the effective bound for the attribute at {@code typeIndex}, or {@code null} if
     * no bounding is active.
     */
    @Nullable
    public IAttributeBound getBound(int typeIndex)
    {
        EntityAttributeValue attr = get(typeIndex);
        return attr != null ? attr.getBound() : null;
    }

    /**
     * Returns the bound cast to {@code type}, or {@code null} if absent or a different
     * implementation.
     */
    @Nullable
    public <T extends IAttributeBound> T getBound(int typeIndex, @Nonnull Class<T> type)
    {
        EntityAttributeValue attr = get(typeIndex);
        return attr != null ? attr.getBound(type) : null;
    }

    /**
     * Sets the bound for this entity's attribute, recalculates, and enqueues a network update.
     * Pass {@code null} to remove bounding entirely.
     *
     * @return the current value <em>before</em> this change, or {@code 0} if index is unknown
     */
    public double setBound(int typeIndex, @Nullable IAttributeBound bound)
    {
        EntityAttributeValue attr = get(typeIndex);
        if (attr == null) return 0.0;
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        double oldValue = attr.getValue();
        attr.setBound(bound);
        recalcInternal(attr);
        double newValue = attr.getValue();
        enqueue(typeIndex, AttributeNetworkUpdate.init(typeIndex, newValue, attr.getModifiers()), oldValue, newValue, type);
        return oldValue;
    }

    /**
     * Removes the bound for this entity's attribute, reverting to no bounding.
     *
     * @return the current value <em>before</em> this change, or {@code 0} if index is unknown
     */
    public double clearBound(int typeIndex)
    {
        return setBound(typeIndex, null);
    }

    // ── Base operations ───────────────────────────────────────────────────────
    public double setBase(int typeIndex, double value)
    {
        EntityAttributeValue attr = get(typeIndex);
        if (attr == null) { LOGGER.atWarning().log("setBase: no attribute at index " + typeIndex); return 0.0; }
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        double oldValue = attr.getValue();
        attr.setBase(value);
        recalcInternal(attr);
        double newValue = attr.getValue();
        enqueue(typeIndex, AttributeNetworkUpdate.baseSet(typeIndex, value), oldValue, newValue, type);
        return oldValue;
    }

    public double adjustBase(int typeIndex, double delta)
    {
        EntityAttributeValue attr = get(typeIndex);
        if (attr == null) { LOGGER.atWarning().log("adjustBase: no attribute at index " + typeIndex); return 0.0; }
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        double oldValue = attr.getValue();
        attr.adjustBase(delta);
        recalcInternal(attr);
        double newValue = attr.getValue();
        enqueue(typeIndex, AttributeNetworkUpdate.baseAdjust(typeIndex, delta), oldValue, newValue, type);
        return oldValue;
    }

    /**
     * Applies an {@link AttributeModifier.ApplicationType#INSTANT} modifier.
     *
     * <p>BASE target: the op is applied directly to {@code base}, then the formula is
     * recalculated ({@code current} follows the new formula result).
     *
     * <p>VALUE target: the op is applied directly to {@code current} without touching
     * {@code base} or triggering a recalculation.
     *
     * @return the current value <em>before</em> this change, or {@code 0} if index is unknown
     */
    public double applyInstant(int typeIndex, @Nonnull AttributeModifier modifier)
    {
        EntityAttributeValue attr = get(typeIndex);
        if (attr == null) { LOGGER.atWarning().log("applyInstant: no attribute at index " + typeIndex); return 0.0; }
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        double oldValue = attr.getValue();
        attr.applyInstant(modifier);
        AttributeNetworkUpdate netUpdate;
        if (modifier.getTarget() == AttributeModifier.ModifierTarget.BASE)
        {
            recalcInternal(attr);
            netUpdate = modifier.getOp() == AttributeModifier.ModifierOp.ADDITIVE
                    ? AttributeNetworkUpdate.baseAdjust(typeIndex, modifier.getAmount())
                    : AttributeNetworkUpdate.baseSet(typeIndex, attr.getBase());
        }
        else // VALUE: directly mutated current, no formula recalculation
        {
            netUpdate = AttributeNetworkUpdate.setCurrent(typeIndex, attr.getValue());
        }
        double newValue = attr.getValue();
        enqueue(typeIndex, netUpdate, oldValue, newValue, type);
        return oldValue;
    }

    // ── Direct current mutation ───────────────────────────────────────────────
    public double setCurrent(int typeIndex, double value)
    {
        EntityAttributeValue attr = get(typeIndex);
        if (attr == null) { LOGGER.atWarning().log("setCurrent: no attribute at index " + typeIndex); return 0.0; }
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        double oldValue = attr.getValue();
        double max = attr.evaluateValue(calculationOrder);
        attr.setCurrent(value, max);
        double newValue = attr.getValue();
        enqueue(typeIndex, AttributeNetworkUpdate.setCurrent(typeIndex, newValue), oldValue, newValue, type);
        return oldValue;
    }

    // ── Breakdown ─────────────────────────────────────────────────────────────
    /**
     * Itemises an attribute's value: who contributed what, in contributions that sum to it exactly.
     *
     * <p>Computed on demand rather than cached. It allocates, so it belongs on a tooltip open or a
     * hit, not in a per-tick sweep — every hot read should keep using {@link #getValue}, which is
     * still a single array index.
     *
     * @return the breakdown, or null when this entity has no such attribute
     */
    @Nullable
    public AttributeBreakdown breakdown(int typeIndex)
    {
        EntityAttributeValue attr = get(typeIndex);
        return attr == null ? null : AttributeBreakdown.of(typeIndex, attr, calculationOrder);
    }

    // ── Explicit recalculation ────────────────────────────────────────────────
    /**
     * Forces recalculation without network tracking or events. Use after loading
     * persisted state or changing {@link #setCalculationOrder}.
     */
    public void recalculate(int typeIndex)
    {
        EntityAttributeValue attr = get(typeIndex);
        if (attr != null) attr.recalculate(calculationOrder);
    }

    /**
     * Sets current to the full formula result — use on spawn and respawn.
     */
    public void recalculateToFull(int typeIndex)
    {
        EntityAttributeValue attr = get(typeIndex);
        if (attr != null) attr.recalculateToFull(calculationOrder);
    }

    /**
     * Syncs the values array with the current asset map. Called automatically after
     * deserialization via the CODEC setter. Also call when new attribute types are loaded
     * at runtime (e.g. from a mod), analogous to {@code EntityStatMap.update()}.
     */
    public void update()
    {
        var assetMap = EntityAttributeType.getAssetMap();

        // Sync existing entries
        for (int i = 0; i < values.length; i++)
        {
            EntityAttributeType type  = assetMap.getAsset(i);
            EntityAttributeValue attr = values[i];
            if (type != null && attr != null) attr.synchronizeAsset(i, type);
        }

        // Expand for newly loaded types
        int count = assetMap.getNextIndex();
        if (count > values.length)
        {
            int oldLen = values.length;
            values = Arrays.copyOf(values, count);
            for (int i = oldLen; i < count; i++)
            {
                EntityAttributeType type = assetMap.getAsset(i);
                if (type == null) continue;

                EntityAttributeValue attr = (unknown != null) ? unknown.remove(type.getId()) : null;
                if (attr != null)
                {
                    attr.synchronizeAsset(i, type);
                }
                else
                {
                    attr = type.createValue(i);
                }
                values[i] = attr;
            }
        }
    }

    // ── Calculation order ─────────────────────────────────────────────────────
    @Nonnull
    public ModifierOp[] getCalculationOrder() {
        return calculationOrder;
    }

    public void setCalculationOrder(@Nonnull ModifierOp[] order) {
        this.calculationOrder = order;
    }

    // ── Network sync ──────────────────────────────────────────────────────────
    @Nonnull
    public Int2ObjectMap<List<AttributeNetworkUpdate>> getSelfUpdates()  {
        return selfUpdates;
    }

    @Nonnull
    public Int2ObjectMap<List<AttributeNetworkUpdate>> getOtherUpdates() {
        return otherUpdates;
    }

    public boolean consumeSelfNetworkOutdated()
    {
        boolean v = selfNetworkOutdated; selfNetworkOutdated = false; return v;
    }

    public boolean consumeNetworkOutdated()
    {
        boolean v = networkOutdated; networkOutdated = false; return v;
    }

    public void clearUpdates()
    {
        selfUpdates.values().forEach(List::clear);
        otherUpdates.values().forEach(List::clear);
    }

    // ── Deferred change tracking ──────────────────────────────────────────────
    /**
     * Type index → effective value before the first change this tick. Drained by the per-tick
     * change system to fire {@link AttributeChangedEvent}. Empty when
     * nothing changed.
     */
    @Nonnull
    public Int2DoubleMap getPendingChanges() {
        return pendingChangeOld;
    }

    public boolean hasPendingChanges() {
        return !pendingChangeOld.isEmpty();
    }

    public void clearPendingChanges() {
        pendingChangeOld.clear();
    }

    @Nonnull
    public Int2ObjectMap<AttributeNetworkUpdate> createInitUpdates()
    {
        Int2ObjectOpenHashMap<AttributeNetworkUpdate> result = new Int2ObjectOpenHashMap<>(values.length);
        for (EntityAttributeValue attr : values)
        {
            if (attr != null && attr.getIndex() >= 0)
            {
                result.put(attr.getIndex(),
                        AttributeNetworkUpdate.init(attr.getIndex(), attr.getValue(), attr.getModifiers()));
            }
        }
        return result;
    }

    // ── Raw array access ──────────────────────────────────────────────────────
    @Nonnull
    public EntityAttributeValue[] getValues() {
        return values;
    }

    public int size() {
        return values.length;
    }

    // ── Clone ─────────────────────────────────────────────────────────────────
    @Override
    public Component<EntityStore> clone()
    {
        EntityAttributeMap copy = new EntityAttributeMap();
        copy.values = new EntityAttributeValue[values.length];
        for (int i = 0; i < values.length; i++)
        {
            if (values[i] != null) copy.values[i] = values[i].clone();
        }
        copy.calculationOrder = this.calculationOrder;
        return copy;
    }

    // ── Internal ─────────────────────────────────────────────────────────────
    private void recalcInternal(@Nonnull EntityAttributeValue attr)
    {
        attr.recalculate(calculationOrder);
    }

    /** Records the pre-change value for {@code typeIndex}, keeping the first old value of the tick. */
    private void recordChange(int typeIndex, double oldValue)
    {
        if (!pendingChangeOld.containsKey(typeIndex)) pendingChangeOld.put(typeIndex, oldValue);
    }

    private void enqueue(int typeIndex, @Nonnull AttributeNetworkUpdate update, double oldValue, double newValue, @Nullable EntityAttributeType type)
    {
        // Record the deferred change here — enqueue is the single choke point every mutation
        // method routes through, so any value change (service-driven or direct) is captured for
        // the per-tick change system. putIfAbsent keeps the first old value across a tick's
        // coalesced mutations.
        if (newValue != oldValue) recordChange(typeIndex, oldValue);

        coalesce(selfUpdates.computeIfAbsent(typeIndex, k -> new ArrayList<>()), update);
        if (newValue != oldValue) selfNetworkOutdated = true;

        if (type != null && type.isShared())
        {
            coalesce(otherUpdates.computeIfAbsent(typeIndex, k -> new ArrayList<>()), update);
            if (newValue != oldValue) networkOutdated = true;
        }
    }

    private static void coalesce(@Nonnull List<AttributeNetworkUpdate> list, @Nonnull AttributeNetworkUpdate update)
    {
        if (!list.isEmpty())
        {
            AttributeNetworkUpdate last = list.getLast();
            if (last.typeIndex == update.typeIndex)
            {
                switch (update.op)
                {
                    case SET_CURRENT, BASE_SET ->
                    {
                        if (last.op == update.op) { last.value = update.value; return; }
                    }
                    case BASE_ADJUST ->
                    {
                        if (last.op == AttributeNetworkUpdate.Op.BASE_ADJUST)
                        {
                            last.value += update.value; return;
                        }
                    }
                }
            }
        }
        list.add(update);
    }

    static
    {
        CODEC = BuilderCodec.builder(EntityAttributeMap.class, EntityAttributeMap::new)
                .append(new KeyedCodec<>("Attributes", new MapCodec<>(EntityAttributeValue.CODEC, HashMap::new, false)),
                        (attributes, value) ->
                        {
                            attributes.unknown = value != null ? new HashMap<>(value) : new HashMap<>();
                            attributes.values = EntityAttributeValue.EMPTY_ARRAY;
                            attributes.update();
                        },
                        attributes ->
                        {
                            HashMap<String, EntityAttributeValue> out = new HashMap<>();
                            if (attributes.unknown != null) out.putAll(attributes.unknown);
                            for (EntityAttributeValue attr : attributes.values)
                            {
                                if (attr != null && attr.getTypeId() != null) out.putIfAbsent(attr.getTypeId(), attr);
                            } return out;}).add()
                .append(new KeyedCodec<>("CalculationOrder", new ArrayCodec<>(new EnumCodec<>(ModifierOp.class), ModifierOp[]::new)), (attributes, value) -> attributes.calculationOrder = value != null && value.length > 0 ? value : DEFAULT_CALCULATION_ORDER, attributes -> attributes.calculationOrder).add()
                .build();
    }
}
