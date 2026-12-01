package me.antir.abilityframework.builtin.ability.components.markers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDef;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDefs;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Every authored (JSON) mark an entity wears, as rows in one component. Unlike a Java
 * {@link IMarker}, authored marks have no fields or code of their own and appear after component
 * registration, so they cannot each be a column.
 *
 * <ul>
 * <li>No marks means no component. A signal bridge asks {@link #reactsTo} (one AND on
 *     {@link #signalMask}) before scanning rows.</li>
 * <li>Rows are parallel arrays (grown by doubling, never shrunk); per-row data is a slice of one
 *     shared float pool ({@link #dataAt}, {@link #dataLen}).</li>
 * <li>Only rows whose definition says {@code "Persist": true} are saved, as seconds left plus the
 *     wall clock; offline time counts. Default off.</li>
 * <li>A restored row whose definition is gone is kept, inert, until the file returns.</li>
 * <li>The row arrays are a parallel set: a new one must be handled in {@link #clone()}, grow() and
 *     {@link #removeAt} together.</li>
 * </ul>
 */
public final class DynamicMarkers implements IMarker
{
    private static final int[] NO_INTS = new int[0];
    private static final long[] NO_LONGS = new long[0];
    private static final float[] NO_FLOATS = new float[0];
    private static final String[] NO_NAMES = new String[0];
    private static final MarkerDef[] NO_DEFS = new MarkerDef[0];
    @SuppressWarnings("unchecked")
    private static final Ref<EntityStore>[] NO_REFS = new Ref[0];

    /** Use count for a mark that never runs out. */
    public static final int UNLIMITED = 0;

    // ======================== FAST TESTS ========================
    /** Presence bits for marker ids below {@link MarkerSignal#MASK_WIDTH}. */
    public long presentMask;

    /** Every signal any live row here reacts to. */
    public long signalMask;

    // ======================== ROWS ========================
    private int[] defId = NO_INTS;
    /** Absolute world tick the row lapses on; 0 = never. */
    private long[] until = NO_LONGS;
    /** Seconds left as restored from disk, before a tick existed to turn them into a deadline. */
    private float[] pending = NO_FLOATS;
    private int[] uses = NO_INTS;
    /** The level of the cast that applied the mark; what a reaction's formulas resolve against. */
    private int[] level = NO_INTS;
    /**
     * The interned ability that placed the mark, or 0 (command, NPC, host Java). Read by
     * {@code MarkFocus} to drop a focused mark when its technique is put down; 0 rows are left alone.
     */
    private int[] ability = NO_INTS;
    private boolean[] persist = new boolean[0];
    private MarkerDef[] def = NO_DEFS;
    /** Who placed it. Session-only. */
    private Ref<EntityStore>[] source = NO_REFS;

    private int[] dataAt = NO_INTS;
    private int[] dataLen = NO_INTS;
    private float[] data = NO_FLOATS;
    private int dataUsed;

    private int count;

    /** Set by decode; cleared by the first {@link #restore} that has a tick to rebuild deadlines with. */
    private boolean restorePending;

    /**
     * The {@link MarkerDefs} epoch the definition links were made at. Starts stale so a decoded
     * component links on first use (marker files may compile after decode); a hot reload re-links lazily.
     */
    private transient int defGeneration = -1;

    // Encode staging, sampled once by the Names column so every column describes the same rows.
    private transient int[] savedRows = NO_INTS;
    private transient long savedAtMs;

    /** Tick and rate of the last write ({@link #stampClock}); encode has no world to convert deadlines with. */
    private long encodeTick;
    /** Hytale's rate, for an encode before any write has stamped one. */
    private int encodeTps = 30;

    // Decode landing zone; drained by resolveDecoded().
    private String[] decodedNames = NO_NAMES;
    private float[] decodedLeft = NO_FLOATS;
    private int[] decodedUses = NO_INTS;
    private int[] decodedLevels = NO_INTS;
    private float[] decodedData = NO_FLOATS;
    private int[] decodedDataLens = NO_INTS;
    private long decodedSavedAtMs;

    public static ComponentType<EntityStore, DynamicMarkers> getComponentType() {
        return AbilityModule.get().getDynamicMarkersComponentType();
    }


    public int count() {
        return this.count;
    }

    public boolean isEmpty() {
        return this.count == 0;
    }

    public int defIdAt(int index) {
        return this.defId[index];
    }

    @Nullable
    public MarkerDef defAt(int index) {
        return this.def[index];
    }

    public int usesAt(int index) {
        return this.uses[index];
    }

    public int levelAt(int index) {
        return this.level[index];
    }

    /** 0 for a row that never lapses. */
    public long remainingAt(int index, long tick) {
        return this.until[index] > 0L ? Math.max(0L, this.until[index] - tick) : 0L;
    }

    // ======================== QUERY ========================
    /** What a signal bridge calls first; one AND in the common case. */
    public boolean reactsTo(int signalId)
    {
        long bit = MarkerSignal.bit(signalId);
        // A signal past the mask width cannot be tested by mask, so anything reactive is a candidate.
        return bit != 0L ? (this.signalMask & bit) != 0L : this.signalMask != 0L;
    }

    /** The row a marker id is on, or -1; a lapsed row reads as absent. */
    public int indexOf(int markerId, long tick)
    {
        long bit = MarkerDefs.bit(markerId);
        if (bit != 0L && (this.presentMask & bit) == 0L) return -1;

        for (int i = 0; i < this.count; i++)
        {
            if (this.defId[i] == markerId && !lapsed(i, tick)) return i;
        }
        return -1;
    }

    public boolean has(int markerId, long tick) {
        return indexOf(markerId, tick) >= 0;
    }

    /**
     * What {@code Marker.<Id>} reads: uses left, 1 for a present unlimited mark, 0 when absent. So
     * {@code Marker.Stacks >= 3} and a bare {@code "Require": "Marker.Exposed"} both work.
     */
    public float strength(int markerId, long tick)
    {
        int index = indexOf(markerId, tick);
        if (index < 0) return 0.0f;
        return this.uses[index] > 0 ? this.uses[index] : 1.0f;
    }

    private boolean lapsed(int index, long tick) {
        return this.until[index] > 0L && tick >= this.until[index];
    }

    /** 0 when the row carries no such slot. */
    public float dataAt(int index, int slot)
    {
        if (index < 0 || index >= this.count || slot < 0 || slot >= this.dataLen[index]) return 0.0f;
        return this.data[this.dataAt[index] + slot];
    }

    // ======================== MUTATION ========================
    /**
     * Applies a mark, refreshing an existing row of the same id rather than stacking a second (counts
     * belong in {@code Data} or {@code Uses}).
     *
     * @param values starting data in the definition's slot order, or null to take its defaults
     * @return the row index
     */
    public int put(int markerId, @Nullable MarkerDef definition, long until, int uses, int level,
                   int ability, @Nullable Ref<EntityStore> source, @Nullable float[] values)
    {
        int length = values != null ? values.length : (definition != null ? definition.defaults().length : 0);

        int index = rowOf(markerId);
        // Data length changed (reloaded definition): drop and re-add rather than overrun the slice.
        if (index >= 0 && this.dataLen[index] != length)
        {
            removeAt(index);
            index = -1;
        }
        if (index < 0)
        {
            grow();
            index = this.count++;
            this.dataAt[index] = allocate(length);
            this.dataLen[index] = length;
        }

        this.defId[index] = markerId;
        this.def[index] = definition;
        this.until[index] = until;
        this.pending[index] = 0.0f;
        this.uses[index] = Math.max(0, uses);
        this.level[index] = Math.max(1, level);
        this.ability[index] = Math.max(0, ability);
        this.persist[index] = definition != null && definition.persists();
        this.source[index] = source;

        float[] seed = values != null ? values : (definition != null ? definition.defaults() : null);
        for (int slot = 0; slot < length; slot++)
            this.data[this.dataAt[index] + slot] = seed != null && slot < seed.length ? seed[slot] : 0.0f;

        rebuildMasks();
        return index;
    }

    /** 0 for a row no ability placed. See {@link #focusedAt}. */
    public int abilityAt(int index) {
        return index >= 0 && index < this.count ? this.ability[index] : 0;
    }

    /** Whether the row's definition asked to be dropped when its technique is put down. */
    public boolean focusedAt(int index) {
        return index >= 0 && index < this.count && this.def[index] != null && this.def[index].focused();
    }

    /** Whether the row was placed by its wearer; false for a restored row (no source). */
    public boolean isSelfMarkAt(int index, @Nullable Ref<EntityStore> carrier)
    {
        if (index < 0 || index >= this.count || carrier == null) return false;

        Ref<EntityStore> placed = this.source[index];
        return placed != null && placed.equals(carrier);
    }

    public void setData(int index, int slot, float value)
    {
        if (index < 0 || index >= this.count || slot < 0 || slot >= this.dataLen[index]) return;
        this.data[this.dataAt[index] + slot] = value;
    }

    /**
     * Spends one use, removing the mark when it runs out. An {@link #UNLIMITED} mark is untouched.
     *
     * @return true when the mark is now gone
     */
    public boolean spend(int index)
    {
        if (index < 0 || index >= this.count || this.uses[index] == UNLIMITED) return false;

        if (--this.uses[index] > 0) return false;
        removeAt(index);
        return true;
    }

    public boolean remove(int markerId)
    {
        boolean removed = false;
        for (int i = this.count - 1; i >= 0; i--)
        {
            if (this.defId[i] != markerId) continue;
            removeAt(i);
            removed = true;
        }
        return removed;
    }

    public void removeAt(int index)
    {
        if (index < 0 || index >= this.count) return;

        // Every removal path funnels here, so an Ended reaction is queued exactly once. Drained by
        // DynamicMarkerSystems.Sweep, which has the command buffer a teardown needs.
        if (this.def[index] != null && this.def[index].reactionTo(MarkerSignal.ENDED) != null)
        {
            if (this.ended == null) this.ended = new java.util.ArrayList<>(2);
            this.ended.add(new Ended(this.def[index], this.level[index]));
        }

        // Reclaim the data slice while this row's offset is still valid; later offsets shift down.
        int at = this.dataAt[index];
        int length = this.dataLen[index];
        if (length > 0)
        {
            System.arraycopy(this.data, at + length, this.data, at, this.dataUsed - (at + length));
            this.dataUsed -= length;
            for (int i = 0; i < this.count; i++)
            {
                if (this.dataAt[i] > at) this.dataAt[i] -= length;
            }
        }

        int last = --this.count;
        if (index != last)
        {
            this.defId[index] = this.defId[last];
            this.until[index] = this.until[last];
            this.pending[index] = this.pending[last];
            this.uses[index] = this.uses[last];
            this.level[index] = this.level[last];
            this.ability[index] = this.ability[last];
            this.persist[index] = this.persist[last];
            this.def[index] = this.def[last];
            this.source[index] = this.source[last];
            this.dataAt[index] = this.dataAt[last];
            this.dataLen[index] = this.dataLen[last];
        }
        this.def[last] = null;
        this.source[last] = null;
        rebuildMasks();
    }

    /** Owed Ended reactions, oldest first; null until one is. Transient (what they undo is session-local). */
    private transient java.util.List<Ended> ended;

    public record Ended(MarkerDef def, int level) {}

    public java.util.List<Ended> drainEnded()
    {
        java.util.List<Ended> owed = this.ended;
        this.ended = null;
        return owed != null ? owed : java.util.List.of();
    }

    public boolean hasEnded() {
        return this.ended != null && !this.ended.isEmpty();
    }

    /**
     * Drops lapsed rows; true when anything went. Swept eagerly, unlike blocks: a lapsed reactive mark
     * must stop intercepting before the next event.
     */
    public boolean sweep(long tick)
    {
        boolean removed = false;
        for (int i = this.count - 1; i >= 0; i--)
        {
            if (!lapsed(i, tick)) continue;
            removeAt(i);
            removed = true;
        }
        return removed;
    }

    /** What a death clears: every non-persistent row. */
    public boolean clearTemporary()
    {
        boolean removed = false;
        for (int i = this.count - 1; i >= 0; i--)
        {
            if (this.persist[i]) continue;
            removeAt(i);
            removed = true;
        }
        return removed;
    }

    /**
     * Re-links definitions and turns restored seconds into deadlines. Called on attach and after a
     * reload; decode has no tick and may precede marker compilation.
     */
    public void restore(long tick, int tps)
    {
        this.restorePending = false;
        this.defGeneration = MarkerDefs.generation();

        for (int i = 0; i < this.count; i++)
        {
            MarkerDef definition = MarkerDefs.byId(this.defId[i]);
            if (definition != null) this.def[i] = definition;

            if (this.pending[i] > 0.0f)
            {
                this.until[i] = tick + Math.max(1L, (long) Math.ceil(this.pending[i] * Math.max(1, tps)));
                this.pending[i] = 0.0f;
            }
        }
        rebuildMasks();
    }

    /**
     * Called on the signal path: {@link #signalMask} is built from the definitions, so an unlinked
     * row would react to nothing.
     */
    public void linkIfStale(long tick, int tps)
    {
        if (this.defGeneration == MarkerDefs.generation()) return;
        restore(tick, tps);
    }

    // ======================== MARKER LIFECYCLE ========================
    /** Registered with {@code MarkerLifetime.REACT}, whose {@code Boundary} half fires this on load too. */
    @Override
    public void onAttached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands)
    {
        if (!this.restorePending) return;
        restore(store.getExternalData().getWorld().getTick(), store.getExternalData().getWorld().getTps());
    }

    private int rowOf(int markerId)
    {
        for (int i = 0; i < this.count; i++)
        {
            if (this.defId[i] == markerId) return i;
        }
        return -1;
    }

    private void rebuildMasks()
    {
        long present = 0L;
        long signals = 0L;
        for (int i = 0; i < this.count; i++)
        {
            present |= MarkerDefs.bit(this.defId[i]);
            MarkerDef definition = this.def[i];
            if (definition != null) signals |= definition.signalMask();
        }
        this.presentMask = present;
        this.signalMask = signals;
    }

    private int allocate(int length)
    {
        if (length == 0) return this.dataUsed;

        if (this.dataUsed + length > this.data.length)
            this.data = Arrays.copyOf(this.data, Math.max(this.dataUsed + length, Math.max(8, this.data.length * 2)));

        int at = this.dataUsed;
        this.dataUsed += length;
        return at;
    }

    @SuppressWarnings("unchecked")
    private void grow()
    {
        if (this.count < this.defId.length) return;

        int size = Math.max(4, this.count * 2);
        this.defId = Arrays.copyOf(this.defId, size);
        this.until = Arrays.copyOf(this.until, size);
        this.pending = Arrays.copyOf(this.pending, size);
        this.uses = Arrays.copyOf(this.uses, size);
        this.level = Arrays.copyOf(this.level, size);
        this.ability = Arrays.copyOf(this.ability, size);
        this.persist = Arrays.copyOf(this.persist, size);
        this.def = Arrays.copyOf(this.def, size);
        this.source = Arrays.copyOf(this.source, size);
        this.dataAt = Arrays.copyOf(this.dataAt, size);
        this.dataLen = Arrays.copyOf(this.dataLen, size);
    }

    // ======================== PERSISTENCE ========================
    /** Called by the {@code Names} column (encoded first); the other columns read what it staged. */
    private void snapshot()
    {
        this.savedAtMs = System.currentTimeMillis();

        int keep = 0;
        for (int i = 0; i < this.count; i++)
        {
            if (savable(i)) keep++;
        }

        int[] rows = keep == 0 ? NO_INTS : new int[keep];
        for (int i = 0, at = 0; i < this.count && at < keep; i++)
        {
            if (savable(i)) rows[at++] = i;
        }
        this.savedRows = rows;
    }

    private boolean savable(int index)
    {
        if (!this.persist[index]) return false;
        return this.until[index] <= 0L || this.encodeTick < this.until[index];
    }

    private int[] staged()
    {
        if (this.savedRows == NO_INTS && this.savedAtMs == 0L) snapshot();
        return this.savedRows;
    }

    /** 0 for a row that never lapses. */
    private float secondsLeft(int index, long tick, int tps)
    {
        if (this.pending[index] > 0.0f) return this.pending[index];
        if (this.until[index] <= 0L) return 0.0f;
        return Math.max(0.0f, (this.until[index] - tick) / (float) Math.max(1, tps));
    }

    public String[] savedNames()
    {
        snapshot();
        String[] out = new String[this.savedRows.length];
        for (int i = 0; i < out.length; i++)
        {
            String name = MarkerDefs.nameOf(this.defId[this.savedRows[i]]);
            out[i] = name != null ? name : "";
        }
        return out;
    }

    /** Converted against the tick stamped by the last write. */
    public float[] savedLeft()
    {
        int[] rows = staged();
        float[] out = new float[rows.length];
        for (int i = 0; i < out.length; i++)
            out[i] = secondsLeft(rows[i], this.encodeTick, this.encodeTps);
        return out;
    }

    public int[] savedUses()
    {
        int[] rows = staged();
        int[] out = new int[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = this.uses[rows[i]];
        return out;
    }

    public int[] savedLevels()
    {
        int[] rows = staged();
        int[] out = new int[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = this.level[rows[i]];
        return out;
    }

    public int[] savedDataLens()
    {
        int[] rows = staged();
        int[] out = new int[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = this.dataLen[rows[i]];
        return out;
    }

    /** Flattened; {@code DataLens} slices it. */
    public float[] savedData()
    {
        int[] rows = staged();
        int total = 0;
        for (int row : rows) total += this.dataLen[row];

        float[] out = new float[total];
        for (int i = 0, at = 0; i < rows.length; i++)
        {
            System.arraycopy(this.data, this.dataAt[rows[i]], out, at, this.dataLen[rows[i]]);
            at += this.dataLen[rows[i]];
        }
        return out;
    }

    public long savedAt()
    {
        staged();
        return this.savedAtMs;
    }

    /** Must be called by whatever places a mark; a save converts deadlines against it. */
    public void stampClock(long tick, int tps)
    {
        this.encodeTick = tick;
        this.encodeTps = Math.max(1, tps);
    }

    public void setSavedNames(String[] value) {
        this.decodedNames = value != null ? value : NO_NAMES;
    }

    public void setSavedLeft(float[] value) {
        this.decodedLeft = value != null ? value : NO_FLOATS;
    }

    public void setSavedUses(int[] value) {
        this.decodedUses = value != null ? value : NO_INTS;
    }

    public void setSavedLevels(int[] value) {
        this.decodedLevels = value != null ? value : NO_INTS;
    }

    public void setSavedDataLens(int[] value) {
        this.decodedDataLens = value != null ? value : NO_INTS;
    }

    public void setSavedData(float[] value) {
        this.decodedData = value != null ? value : NO_FLOATS;
    }

    public void setSavedAt(long value) {
        this.decodedSavedAtMs = value;
    }

    /**
     * Rebuilds the rows, ageing timed ones by offline time. Definitions are linked later by
     * {@link #restore}, since decode may precede marker compilation.
     */
    public void resolveDecoded()
    {
        int rows = this.decodedNames.length;
        if (rows == 0) return;

        float offline = this.decodedSavedAtMs > 0L
            ? Math.max(0L, System.currentTimeMillis() - this.decodedSavedAtMs) / 1000.0f
            : 0.0f;

        this.count = 0;
        this.dataUsed = 0;
        for (int i = 0, readAt = 0; i < rows; i++)
        {
            int length = i < this.decodedDataLens.length ? Math.max(0, this.decodedDataLens[i]) : 0;
            int from = readAt;
            readAt += length;

            String name = this.decodedNames[i];
            if (name == null || name.isEmpty()) continue;

            float saved = i < this.decodedLeft.length ? this.decodedLeft[i] : 0.0f;
            float left = saved - offline;
            if (saved > 0.0f && left <= 0.0f) continue;

            grow();
            int index = this.count++;
            this.defId[index] = MarkerDefs.id(name);
            this.def[index] = null;
            this.until[index] = 0L;
            this.pending[index] = saved > 0.0f ? left : 0.0f;
            this.uses[index] = i < this.decodedUses.length ? this.decodedUses[i] : UNLIMITED;
            this.level[index] = i < this.decodedLevels.length ? Math.max(1, this.decodedLevels[i]) : 1;
            // Not persisted (interned indexes shift), so a restored row belongs to no ability.
            this.ability[index] = 0;
            // Restored rows persist; a definition that turned Persist off applies on the next put().
            this.persist[index] = true;
            this.source[index] = null;
            this.dataAt[index] = allocate(length);
            this.dataLen[index] = length;
            for (int slot = 0; slot < length; slot++)
            {
                this.data[this.dataAt[index] + slot] =
                    from + slot < this.decodedData.length ? this.decodedData[from + slot] : 0.0f;
            }
        }

        this.restorePending = true;
        rebuildMasks();

        this.decodedNames = NO_NAMES;
        this.decodedLeft = NO_FLOATS;
        this.decodedUses = NO_INTS;
        this.decodedLevels = NO_INTS;
        this.decodedData = NO_FLOATS;
        this.decodedDataLens = NO_INTS;
    }

    public static final BuilderCodec<DynamicMarkers> CODEC =
        BuilderCodec.builder(DynamicMarkers.class, DynamicMarkers::new)
            // Names must be first: encoding it samples the clock and stages the rows.
            .append(new KeyedCodec<>("Names", Codec.STRING_ARRAY),
                DynamicMarkers::setSavedNames, DynamicMarkers::savedNames)
            .documentation("The marker id each row wears, by NAME — indexes shift between sessions and a name does not.").add()
            .append(new KeyedCodec<>("Left", Codec.FLOAT_ARRAY),
                DynamicMarkers::setSavedLeft, DynamicMarkers::savedLeft)
            .documentation("Seconds left at the moment of the save; 0 for a mark that never lapses on its own.").add()
            .append(new KeyedCodec<>("Uses", Codec.INT_ARRAY),
                DynamicMarkers::setSavedUses, DynamicMarkers::savedUses)
            .documentation("Reactions left before the mark removes itself; 0 is unlimited.").add()
            .append(new KeyedCodec<>("Levels", Codec.INT_ARRAY),
                DynamicMarkers::setSavedLevels, DynamicMarkers::savedLevels)
            .documentation("The level of the cast that applied each mark — what its reaction's formulas resolve against.").add()
            .append(new KeyedCodec<>("DataLens", Codec.INT_ARRAY),
                DynamicMarkers::setSavedDataLens, DynamicMarkers::savedDataLens)
            .documentation("How many numbers each row carries. Slices the flat Data array below.").add()
            .append(new KeyedCodec<>("Data", Codec.FLOAT_ARRAY),
                DynamicMarkers::setSavedData, DynamicMarkers::savedData)
            .documentation("Every row's data, flattened in row order. Key NAMES come from the definition, not from here.").add()
            .append(new KeyedCodec<>("SavedAt", Codec.LONG),
                DynamicMarkers::setSavedAt, DynamicMarkers::savedAt)
            .documentation("Wall clock at the save, so time spent offline counts against every timed mark.").add()
            .afterDecode(DynamicMarkers::resolveDecoded)
            .build();

    @Override
    public Component<EntityStore> clone()
    {
        DynamicMarkers copy = new DynamicMarkers();
        copy.presentMask = this.presentMask;
        copy.signalMask = this.signalMask;
        copy.defId = this.defId.clone();
        copy.until = this.until.clone();
        copy.pending = this.pending.clone();
        copy.uses = this.uses.clone();
        copy.level = this.level.clone();
        // Every row array must be cloned: grow() keys off defId.length, so a missed one is never widened.
        copy.ability = this.ability.clone();
        copy.persist = this.persist.clone();
        copy.def = this.def.clone();
        copy.source = this.source.clone();
        copy.dataAt = this.dataAt.clone();
        copy.dataLen = this.dataLen.clone();
        copy.data = this.data.clone();
        copy.dataUsed = this.dataUsed;
        copy.count = this.count;
        copy.restorePending = this.restorePending;
        copy.defGeneration = this.defGeneration;
        copy.encodeTick = this.encodeTick;
        copy.encodeTps = this.encodeTps;
        return copy;
    }

    @Override
    public String toString() {
        return "DynamicMarkers{" + this.count + " marks}";
    }
}
