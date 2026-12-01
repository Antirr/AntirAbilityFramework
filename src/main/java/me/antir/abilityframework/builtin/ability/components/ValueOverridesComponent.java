package me.antir.abilityframework.builtin.ability.components;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.SourcedRow;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.data.values.FieldMatcher;
import me.antir.abilityframework.builtin.ability.data.values.FieldPath;
import me.antir.abilityframework.builtin.ability.data.values.ProgramLink;
import me.antir.abilityframework.builtin.ability.data.values.Value;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Runtime ({@code Bind}: Cast) value modifiers on one entity: numbers a buff, vow, domain or
 * attribute shifts right now without a recompile. Build-bound modifiers bake into variants instead.
 *
 * <p>A row is a {@link FieldMatcher}, a wildcardable field path plus tag requirements:
 * <pre>
 *   #Fire_Ball/Cast/Damage                  one number of one move
 *   #Damage                                 every Damage field in the game
 *   #*  all:[Cost]                          every price, whatever it is paid in
 *   #*  all:[Cost, CursedEnergy]            every cursed energy price
 *   #*  all:[Cost, CursedEnergy, Domain]    the cursed energy price of Domain abilities
 *   #*  all:[Cooldown]                      every cooldown, and no cost
 * </pre>
 *
 * <ul>
 * <li>{@link #bloom} is a 64-bit union over field ids, so most {@link Value} reads reject with one AND.
 *     A matcher that does not pin a field saturates it (always scan).</li>
 * <li>Rows are keyed by source: re-granting replaces rather than stacks.</li>
 * <li>Standing rows persist, aged by offline time. Derived rows (attribute, trait, gate) are not
 *     saved; {@code ValueModifierSources} regrants them on join and respawn.</li>
 * </ul>
 */
public final class ValueOverridesComponent implements Component<EntityStore>
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final Row[] NO_ROWS = new Row[0];
    private static final String[] NO_NAMES = new String[0];
    private static final float[] NO_FLOATS = new float[0];

    /** Separates tag spellings inside one persisted cell. */
    public static final char TAG_SEPARATOR = '|';

    /**
     * One source's modifier. Immutable, so {@link #clone()} can share the array. Keeps the authored
     * path and tag spellings for disk because the compiled matcher is session-scoped.
     */
    public static final class Row extends SourcedRow<Row>
    {
        private final FieldMatcher matcher;

        private final String path;
        private final String[] all;
        private final String[] any;

        private final float add;
        private final float mul;

        /** {@code source} is who granted it: {@code "Overtaxed"}, {@code "attribute:Efficiency"}. */
        Row(String source, FieldMatcher matcher, String path, String[] all, String[] any,
            float add, float mul, long until, long untilMs, float pendingSeconds, boolean persist)
        {
            super(source, until, untilMs, pendingSeconds, persist);
            this.matcher = matcher;
            this.path = path;
            this.all = all != null ? all : NO_NAMES;
            this.any = any != null ? any : NO_NAMES;
            this.add = add;
            this.mul = mul;
        }

        public FieldMatcher matcher() {
            return this.matcher;
        }

        public float add() {
            return this.add;
        }

        public float mult() {
            return this.mul;
        }

        @Override
        public Row withDeadline(long until, long untilMs)
        {
            return new Row(this.source, this.matcher, this.path, this.all, this.any, this.add, this.mul,
                until, untilMs, 0.0f, this.persist);
        }

        @Override
        public String toString()
        {
            StringBuilder out = new StringBuilder(this.source).append(": ").append(this.matcher);
            if (this.add != 0.0f) out.append(" +").append(this.add);
            if (this.mul != 1.0f) out.append(" x").append(this.mul);
            if (this.until() > 0L) out.append(", until ").append(this.until());
            return out.toString();
        }
    }

    /** Union of the field bits every live row can touch; saturated by a field-wildcard row. */
    public long bloom;

    /** Copy-on-write. */
    private Row[] rows = NO_ROWS;

    /** Set by decode; cleared by the first read that has a tick to rebuild deadlines with. */
    private boolean pending;

    /** Bumped on every grant and revoke; a live cast re-resolves its scratch only when this moved. */
    public int version = 1;

    // Encode staging, sampled once by the Sources column so every column describes the same rows.
    private transient Row[] savedRows = NO_ROWS;
    private transient long savedAtMs;

    // Decode landing zone; drained by resolveDecoded().
    private String[] decodedSources = NO_NAMES;
    private String[] decodedPaths = NO_NAMES;
    private String[] decodedAll = NO_NAMES;
    private String[] decodedAny = NO_NAMES;
    private float[] decodedAdd = NO_FLOATS;
    private float[] decodedMul = NO_FLOATS;
    private float[] decodedLeft = NO_FLOATS;
    private long decodedSavedAtMs;

    public static ComponentType<EntityStore, ValueOverridesComponent> getComponentType() {
        return AbilityModule.get().getValueOverridesComponentType();
    }


    /** Used by {@code ValueModifier}, which compiles the matcher and clamps before calling. */
    public static Row row(String source, FieldMatcher matcher, String path, String[] all, String[] any,
                          float add, float mul, long until, long untilMs, boolean persist)
    {
        return new Row(source, matcher, path, all, any, add, mul, until, untilMs, 0.0f, persist);
    }

    // ======================== APPLYING ========================
    /**
     * {@code (value + sum of adds) x product of mults}, order-independent. Accumulates in double to
     * avoid compounding float error. Expiry is lazy, checked here.
     */
    public float apply(long valuePath, long valueTags, @Nullable IntSet nativeTags, float value,
                       long tick, int tps)
    {
        if (this.pending) restore(tick, tps);

        Row[] rows = this.rows;
        double sum = 0.0;
        double product = 1.0;
        for (int i = 0; i < rows.length; i++)
        {
            Row row = rows[i];
            if (row.lapsed(tick)) continue;
            if (!row.matcher.matches(valuePath, valueTags, nativeTags)) continue;
            sum += row.add;
            product *= row.mul;
        }
        return (float) (((double) value + sum) * product);
    }

    /** Rows currently touching a number, for inspect and tooltips. Allocates; never on a resolve path. */
    public Row[] explain(long valuePath, long valueTags, @Nullable IntSet nativeTags, long tick)
    {
        Row[] rows = this.rows;
        int hits = 0;
        for (Row row : rows)
        {
            if (!row.lapsed(tick) && row.matcher.matches(valuePath, valueTags, nativeTags)) hits++;
        }
        if (hits == 0) return NO_ROWS;

        Row[] out = new Row[hits];
        for (int i = 0, at = 0; i < rows.length && at < hits; i++)
        {
            if (!rows[i].lapsed(tick) && rows[i].matcher.matches(valuePath, valueTags, nativeTags))
                out[at++] = rows[i];
        }
        return out;
    }

    // ======================== GRANTING ========================
    public void set(Row row)
    {
        if (row == null) return;

        // A replaced row may have carried bits nothing else does; an appended one only adds its own.
        boolean replacing = has(row.source);
        this.rows = SourcedRow.put(this.rows, row);
        if (replacing) rebuildBloom();
        else this.bloom |= bloomFor(row.matcher);
        this.version++;
    }

    public boolean clear(@Nullable String source)
    {
        int at = SourcedRow.indexOf(this.rows, source);
        if (at < 0) return false;
        this.rows = SourcedRow.without(this.rows, at, NO_ROWS);
        rebuildBloom();
        this.version++;
        return true;
    }

    public void clear()
    {
        this.rows = NO_ROWS;
        this.bloom = 0L;
        this.version++;
    }

    /** Housekeeping only ({@link #apply} skips lapsed rows): reclaims their bloom bits. */
    public boolean sweep(long tick)
    {
        Row[] kept = SourcedRow.live(this.rows, tick, NO_ROWS);
        if (kept == this.rows) return false;
        this.rows = kept;
        rebuildBloom();
        this.version++;
        return true;
    }

    public boolean has(String source) {
        return SourcedRow.indexOf(this.rows, source) >= 0;
    }

    /** Live array; never write through it. */
    public Row[] rows() {
        return this.rows;
    }

    public boolean isEmpty() {
        return this.rows.length == 0;
    }

    public int size() {
        return this.rows.length;
    }

    /** Turns restored seconds into tick deadlines; decode has no world tick to do it with. */
    public void restore(long tick, int tps)
    {
        this.pending = false;
        Row[] resolved = SourcedRow.restored(this.rows, tick, tps);
        if (resolved != null) this.rows = resolved;
    }

    private void rebuildBloom()
    {
        long rebuilt = 0L;
        for (Row row : this.rows)
            rebuilt |= bloomFor(row.matcher);
        this.bloom = rebuilt;
    }

    /** A field-pinning matcher contributes one bit; anything else saturates. */
    private static long bloomFor(FieldMatcher matcher)
    {
        return matcher.constrainsField() ? FieldPath.bloomBit(matcher.path) : ~0L;
    }

    // ======================== PERSISTENCE ========================
    /** Called by the {@code Sources} column (encoded first); the other columns read what it staged. */
    private void snapshot()
    {
        this.savedAtMs = System.currentTimeMillis();
        this.savedRows = SourcedRow.savable(this.rows, this.savedAtMs, NO_ROWS);
    }

    private Row[] staged()
    {
        if (this.savedRows == NO_ROWS && this.savedAtMs == 0L) snapshot();
        return this.savedRows;
    }

    public String[] savedSources()
    {
        snapshot();
        String[] out = new String[this.savedRows.length];
        for (int i = 0; i < out.length; i++) out[i] = this.savedRows[i].source;
        return out;
    }

    public String[] savedPaths()
    {
        Row[] rows = staged();
        String[] out = new String[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = rows[i].path;
        return out;
    }

    public String[] savedAll()
    {
        Row[] rows = staged();
        String[] out = new String[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = join(rows[i].all);
        return out;
    }

    public String[] savedAny()
    {
        Row[] rows = staged();
        String[] out = new String[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = join(rows[i].any);
        return out;
    }

    public float[] savedAdd()
    {
        Row[] rows = staged();
        float[] out = new float[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = rows[i].add;
        return out;
    }

    public float[] savedMul()
    {
        Row[] rows = staged();
        float[] out = new float[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = rows[i].mul;
        return out;
    }

    public float[] savedLeft()
    {
        Row[] rows = staged();
        float[] out = new float[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = rows[i].secondsLeft(this.savedAtMs);
        return out;
    }

    public long savedAt()
    {
        staged();
        return this.savedAtMs;
    }

    public void setSavedSources(String[] value) {
        this.decodedSources = value != null ? value : NO_NAMES;
    }

    public void setSavedPaths(String[] value) {
        this.decodedPaths = value != null ? value : NO_NAMES;
    }

    public void setSavedAll(String[] value) {
        this.decodedAll = value != null ? value : NO_NAMES;
    }

    public void setSavedAny(String[] value) {
        this.decodedAny = value != null ? value : NO_NAMES;
    }

    public void setSavedAdd(float[] value) {
        this.decodedAdd = value != null ? value : NO_FLOATS;
    }

    public void setSavedMul(float[] value) {
        this.decodedMul = value != null ? value : NO_FLOATS;
    }

    public void setSavedLeft(float[] value) {
        this.decodedLeft = value != null ? value : NO_FLOATS;
    }

    public void setSavedAt(long value) {
        this.decodedSavedAtMs = value;
    }

    /**
     * Rebuilds the rows, recompiling matchers and ageing timed rows by offline time. A row whose path
     * no longer resolves is dropped with a warning.
     */
    public void resolveDecoded()
    {
        int length = this.decodedSources.length;
        if (length == 0) return;

        float offline = SourcedRow.offlineSeconds(this.decodedSavedAtMs);

        Row[] restored = new Row[length];
        int at = 0;
        for (int i = 0; i < length; i++)
        {
            String source = this.decodedSources[i];
            if (source == null || source.isEmpty()) continue;

            float saved = i < this.decodedLeft.length ? this.decodedLeft[i] : 0.0f;
            float left = saved - offline;
            if (saved > 0.0f && left <= 0.0f) continue;

            String path = i < this.decodedPaths.length && this.decodedPaths[i] != null
                ? this.decodedPaths[i] : "#*";
            String[] all = split(i < this.decodedAll.length ? this.decodedAll[i] : null);
            String[] any = split(i < this.decodedAny.length ? this.decodedAny[i] : null);

            ProgramLink link = new ProgramLink("restoring modifier '" + source + "'");
            FieldMatcher matcher = FieldMatcher.compile(path, all, any, link);
            if (matcher == null)
            {
                LOGGER.atWarning().log("dropping saved modifier '%s': %s", source, link.firstError());
                continue;
            }

            restored[at++] = new Row(source, matcher, path, all, any,
                i < this.decodedAdd.length ? this.decodedAdd[i] : 0.0f,
                i < this.decodedMul.length ? this.decodedMul[i] : 1.0f,
                0L, 0L, saved > 0.0f ? left : 0.0f, true);
        }

        if (at > 0)
        {
            this.rows = Arrays.copyOf(restored, at);
            this.pending = true;
            rebuildBloom();
        }

        this.decodedSources = NO_NAMES;
        this.decodedPaths = NO_NAMES;
        this.decodedAll = NO_NAMES;
        this.decodedAny = NO_NAMES;
        this.decodedAdd = NO_FLOATS;
        this.decodedMul = NO_FLOATS;
        this.decodedLeft = NO_FLOATS;
    }

    private static String join(String[] tags)
    {
        if (tags == null || tags.length == 0) return "";
        StringBuilder out = new StringBuilder();
        for (String tag : tags)
        {
            if (tag == null || tag.isEmpty()) continue;
            if (out.length() > 0) out.append(TAG_SEPARATOR);
            out.append(tag);
        }
        return out.toString();
    }

    private static String[] split(@Nullable String joined)
    {
        if (joined == null || joined.isEmpty()) return NO_NAMES;
        return joined.split("\\" + TAG_SEPARATOR);
    }

    public static final BuilderCodec<ValueOverridesComponent> CODEC =
        BuilderCodec.builder(ValueOverridesComponent.class, ValueOverridesComponent::new)
            // Sources must be first: encoding it samples the clock and stages the rows.
            .append(new KeyedCodec<>("Sources", Codec.STRING_ARRAY),
                ValueOverridesComponent::setSavedSources, ValueOverridesComponent::savedSources)
            .documentation("Who granted each modifier — the key that replaces or revokes it.").add()
            .append(new KeyedCodec<>("Paths", Codec.STRING_ARRAY),
                ValueOverridesComponent::setSavedPaths, ValueOverridesComponent::savedPaths)
            .documentation("The authored field path each modifier matches: #Fire_Ball/Cast/Damage, #Damage, #*.").add()
            .append(new KeyedCodec<>("All", Codec.STRING_ARRAY),
                ValueOverridesComponent::setSavedAll, ValueOverridesComponent::savedAll)
            .documentation("Tags a number must ALL carry to match, separated by '|' — e.g. Cost|CursedEnergy.").add()
            .append(new KeyedCodec<>("Any", Codec.STRING_ARRAY),
                ValueOverridesComponent::setSavedAny, ValueOverridesComponent::savedAny)
            .documentation("Tags a number must carry at least ONE of, separated by '|'.").add()
            .append(new KeyedCodec<>("Add", Codec.FLOAT_ARRAY),
                ValueOverridesComponent::setSavedAdd, ValueOverridesComponent::savedAdd)
            .documentation("Added to a matching number before any multiplier applies.").add()
            .append(new KeyedCodec<>("Mult", Codec.FLOAT_ARRAY),
                ValueOverridesComponent::setSavedMul, ValueOverridesComponent::savedMul)
            .documentation("Multiplies a matching number; several modifiers compound.").add()
            .append(new KeyedCodec<>("Left", Codec.FLOAT_ARRAY),
                ValueOverridesComponent::setSavedLeft, ValueOverridesComponent::savedLeft)
            .documentation("Seconds left at the moment of the save; 0 for one held until something revokes it.").add()
            // A scalar: a long array's zeroes get minimized to int32 on disk and strict decode rejects them.
            .append(new KeyedCodec<>("SavedAt", Codec.LONG),
                ValueOverridesComponent::setSavedAt, ValueOverridesComponent::savedAt)
            .documentation("Wall clock at the save, so time spent offline counts against every timed modifier.").add()
            .afterDecode(ValueOverridesComponent::resolveDecoded)
            .build();

    @Override
    public Component<EntityStore> clone()
    {
        ValueOverridesComponent copy = new ValueOverridesComponent();
        // Shared: rows are immutable and writes replace the whole array.
        copy.rows = this.rows;
        copy.bloom = this.bloom;
        copy.version = this.version;
        copy.pending = this.pending;
        return copy;
    }

    @Override
    public String toString()
    {
        StringBuilder out = new StringBuilder("ValueOverridesComponent[v").append(this.version).append(']');
        for (Row row : this.rows)
            out.append("\n  ").append(row);
        if (this.bloom == ~0L) out.append("\n  (bloom saturated by a field wildcard: every read scans)");
        return out.toString();
    }
}
