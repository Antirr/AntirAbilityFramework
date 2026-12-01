package me.antir.abilityframework.builtin.ability.components;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.data.SourcedRow;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/**
 * Which abilities an entity may not cast: one set of abilities per placing source. Unlike a cooldown
 * (a debt with a clock), a block is a condition held by someone else until they lift it or it times out.
 *
 * <ul>
 * <li>Nothing blocked means no component; the gate queries this type, so unblocked entities cost nothing.</li>
 * <li>A row is asked for by tags and ability ids ({@link #filter}) and answers with the {@link AbilityKey}s
 *     they cover, expanded against the whole {@link ProgramRegistry} (not what the entity knows), so an
 *     ability learned mid-block is still covered. The expansion is rebuilt whenever a reload bumps
 *     {@link ProgramRegistry#generation()}; only the spelling persists.</li>
 * <li>Rows persist as seconds left plus the wall clock at save; offline time counts against them.
 *     World ticks are rebuilt on the first read ({@link #restore}).</li>
 * <li>An indefinite row is lifted only by its placer calling {@link #clear}. Callers that can be
 *     interrupted must pass a duration as a backstop; truly indefinite blocks belong to a persistent
 *     marker whose {@code onAttached} re-places the row on load.</li>
 * </ul>
 */
public final class AbilityBlockingComponent implements Component<EntityStore>
{
    private static final Row[] NO_ROWS = new Row[0];
    private static final String[] NO_NAMES = new String[0];
    private static final int[] NO_INTS = new int[0];
    private static final float[] NO_FLOATS = new float[0];

    /** Splits a spelling's tag half from its ability half: {@code @arcane.type.technique;Fire_Ball,Ice_Spear}. */
    public static final char ABILITY_SEPARATOR = ';';

    /** One source ({@code "Silence"}, {@code "Domain"}; what a refusal names), one set of abilities. Always saved. */
    public static final class Row extends SourcedRow<Row>
    {
        /** Canonical spelling ({@link #filter}); persisted because ability and tag indexes shift. */
        private final String spelling;
        private final String[] tags;
        private final String[] abilities;
        /** Whether the set is a permit list rather than a deny list. */
        private final boolean only;
        /** The covered keys as of one registry generation. Carried into deadline copies; a stale one is rebuilt. */
        private volatile Covered covered;

        private Row(String source, String spelling, String[] tags, String[] abilities, boolean only,
                    long until, long untilMs, float pendingSeconds, @Nullable Covered covered)
        {
            super(source, until, untilMs, pendingSeconds, true);
            this.spelling = spelling;
            this.tags = tags;
            this.abilities = abilities;
            this.only = only;
            this.covered = covered;
        }

        static Row of(String source, String spelling, boolean only, long until, long untilMs, float pendingSeconds)
        {
            return new Row(source, spelling, tagsOf(spelling), abilitiesOf(spelling), only,
                until, untilMs, pendingSeconds, null);
        }

        @Override
        public Row withDeadline(long until, long untilMs) {
            return new Row(this.source, this.spelling, this.tags, this.abilities, this.only, until, untilMs, 0.0f, this.covered);
        }

        /**
         * Whether this row refuses the ability. A deny row can never block an ability it does not list;
         * an {@code Only} row refuses everything it does not list, so {@code "Only": []} blocks everything.
         */
        public boolean covers(@Nullable AbilityKey ability)
        {
            int index = ability != null ? ability.index() : -1;
            boolean listed = index >= 0 && keys().get(index);
            return this.only != listed;
        }

        /** The keys this row lists, by {@link AbilityKey#index()}; rebuilt once per registry generation. Do not write through it. */
        public BitSet keys()
        {
            int generation = ProgramRegistry.generation();
            Covered covered = this.covered;
            if (covered == null || covered.generation != generation)
            {
                covered = new Covered(generation, expand(this.tags, this.abilities));
                this.covered = covered;
            }
            return covered.keys;
        }

        public String spelling() {
            return this.spelling;
        }

        public boolean only() {
            return this.only;
        }

        @Override
        public String toString() {
            return "Row{" + this.source + (this.only ? " only " : " deny ") + this.spelling
                + (this.until() > 0L ? ", until " + this.until() : "") + "}";
        }
    }

    /** Immutable once built: {@link Row#keys} replaces it rather than writing through it. */
    private record Covered(int generation, BitSet keys) {}

    /** Copy-on-write: blocks change rarely and are read on every cast and every HUD probe. */
    private Row[] rows = NO_ROWS;

    /** Set by decode; cleared by the first {@link #restore} that has a tick to rebuild deadlines with. */
    private boolean pending;

    // Encode staging, sampled once by the Sources column so every column describes the same rows.
    private transient Row[] savedRows = NO_ROWS;
    private transient long savedAtMs;

    // Decode landing zone; drained by resolveDecoded().
    private String[] decodedSources = NO_NAMES;
    private String[] decodedFilters = NO_NAMES;
    private float[] decodedLeft = NO_FLOATS;
    private int[] decodedOnly = NO_INTS;
    private long decodedSavedAtMs;

    public static ComponentType<EntityStore, AbilityBlockingComponent> getComponentType() {
        return AbilityModule.get().getAbilityBlockingComponentType();
    }

    // ======================== SPELLING ========================
    /** Canonical spelling of a tag-only block ({@code @arcane.output.lapse}), the same as a tag cooldown key. */
    public static String filter(@Nullable List<String> tags) {
        return filter(tags, null);
    }

    /**
     * Canonical spelling of a block: the tag cooldown spelling, then {@link #ABILITY_SEPARATOR} and the
     * sorted ability ids when there are any ({@code @arcane.type.technique;Fire_Ball}). A tag-only
     * spelling reads exactly as before, so saves from before ability ids still load.
     */
    public static String filter(@Nullable List<String> tags, @Nullable List<String> abilities)
    {
        List<String> paths = new ArrayList<>(tags != null ? tags.size() : 0);
        if (tags != null)
        {
            for (String path : tags)
            {
                // The separator inside a path would split it on the way back.
                if (path != null && path.indexOf(ABILITY_SEPARATOR) < 0) paths.add(path);
            }
        }
        String spelled = CooldownKeys.spell(paths);
        if (abilities == null || abilities.isEmpty()) return spelled;

        List<String> ids = new ArrayList<>(abilities.size());
        for (String id : abilities)
        {
            if (id == null || id.isEmpty() || id.indexOf(',') >= 0 || id.indexOf(ABILITY_SEPARATOR) >= 0) continue;
            if (!containsIgnoreCase(ids, id)) ids.add(id);
        }
        if (ids.isEmpty()) return spelled;

        ids.sort(String.CASE_INSENSITIVE_ORDER);
        return spelled + ABILITY_SEPARATOR + String.join(",", ids);
    }

    private static boolean containsIgnoreCase(List<String> ids, String id)
    {
        for (String existing : ids)
        {
            if (existing.equalsIgnoreCase(id)) return true;
        }
        return false;
    }

    private static String[] tagsOf(String spelling)
    {
        if (!CooldownKeys.isTagRow(spelling)) return NO_NAMES;
        int end = spelling.indexOf(ABILITY_SEPARATOR);
        if (end < 0) end = spelling.length();
        return end < 2 ? NO_NAMES : spelling.substring(1, end).split(",");
    }

    private static String[] abilitiesOf(String spelling)
    {
        int start = spelling.indexOf(ABILITY_SEPARATOR);
        return start < 0 || start == spelling.length() - 1 ? NO_NAMES : spelling.substring(start + 1).split(",");
    }

    /**
     * Every compiled ability a spelling names, by {@link AbilityKey#index()}. Looks up without minting:
     * an unknown tag or id (a typo, an ability a reload removed) covers nothing and is not remembered.
     */
    private static BitSet expand(String[] tags, String[] abilities)
    {
        BitSet keys = new BitSet();
        for (String tag : tags)
        {
            for (AbilityKey key : ProgramRegistry.keysWithTag(tag)) keys.set(key.index());
        }
        for (String id : abilities)
        {
            AbilityKey key = AbilityKey.find(id);
            if (key != null && ProgramRegistry.of(key) != null) keys.set(key.index());
        }
        return keys;
    }

    // ======================== ASKING ========================
    /**
     * The first live row refusing this ability, or null. Hot path: allocates only on the first read
     * after a reload, when a row rebuilds its keys.
     */
    @Nullable
    public Row blocking(@Nullable AbilityKey ability, long tick, int tps)
    {
        if (this.pending) restore(tick, tps);

        Row[] rows = this.rows;
        for (int i = 0; i < rows.length; i++)
        {
            Row row = rows[i];
            if (!row.lapsed(tick) && row.covers(ability)) return row;
        }
        return null;
    }

    public boolean isEmpty() {
        return this.rows.length == 0;
    }

    // ======================== WRITING ========================
    /** @param spelling from {@link #filter}; null or empty lists nothing (with {@code only}, refuses everything) */
    public void set(String source, @Nullable String spelling, float seconds, boolean only, long tick, int tps)
    {
        String canonical = spelling != null ? spelling : "";
        long ticks = seconds > 0.0f ? SourcedRow.ticks(seconds, tps) : 0L;
        long nowMs = System.currentTimeMillis();

        long until = ticks > 0L ? tick + ticks : 0L;
        long untilMs = ticks > 0L ? nowMs + (long) (seconds * 1000.0f) : 0L;

        // A pulse re-places the same block every tick; keep its expansion instead of redoing it.
        int at = SourcedRow.indexOf(this.rows, source);
        Row previous = at >= 0 ? this.rows[at] : null;
        Row row = previous != null && previous.only == only && previous.spelling.equals(canonical)
            ? previous.withDeadline(until, untilMs)
            : Row.of(source, canonical, only, until, untilMs, 0.0f);

        this.rows = SourcedRow.put(this.rows, row);
    }

    public boolean clear(@Nullable String source)
    {
        int at = SourcedRow.indexOf(this.rows, source);
        if (at < 0) return false;
        this.rows = SourcedRow.without(this.rows, at, NO_ROWS);
        return true;
    }

    /** Drops lapsed rows; true when anything went. Expiry is lazy: the gate calls this when it finds no live row. */
    public boolean sweep(long tick)
    {
        Row[] kept = SourcedRow.live(this.rows, tick, NO_ROWS);
        if (kept == this.rows) return false;
        this.rows = kept;
        return true;
    }

    /** Turns restored seconds into tick deadlines; decode has no world tick to do it with. */
    public void restore(long tick, int tps)
    {
        this.pending = false;
        Row[] resolved = SourcedRow.restored(this.rows, tick, tps);
        if (resolved != null) this.rows = resolved;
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

    public String[] savedFilters()
    {
        Row[] rows = staged();
        String[] out = new String[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = rows[i].spelling;
        return out;
    }

    public float[] savedLeft()
    {
        Row[] rows = staged();
        float[] out = new float[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = rows[i].secondsLeft(this.savedAtMs);
        return out;
    }

    public int[] savedOnly()
    {
        Row[] rows = staged();
        int[] out = new int[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = rows[i].only ? 1 : 0;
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

    public void setSavedFilters(String[] value) {
        this.decodedFilters = value != null ? value : NO_NAMES;
    }

    public void setSavedLeft(float[] value) {
        this.decodedLeft = value != null ? value : NO_FLOATS;
    }

    public void setSavedOnly(int[] value) {
        this.decodedOnly = value != null ? value : NO_INTS;
    }

    public void setSavedAt(long value) {
        this.decodedSavedAtMs = value;
    }

    /** Rebuilds the rows, ageing timed ones by the time offline. */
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

            String spelling = i < this.decodedFilters.length && this.decodedFilters[i] != null
                ? this.decodedFilters[i] : "";
            boolean only = i < this.decodedOnly.length && this.decodedOnly[i] != 0;
            restored[at++] = Row.of(source, spelling, only,
                0L, 0L, saved > 0.0f ? left : 0.0f);
        }

        if (at > 0)
        {
            this.rows = Arrays.copyOf(restored, at);
            this.pending = true;
        }

        this.decodedSources = NO_NAMES;
        this.decodedFilters = NO_NAMES;
        this.decodedLeft = NO_FLOATS;
        this.decodedOnly = NO_INTS;
    }

    public static final BuilderCodec<AbilityBlockingComponent> CODEC =
        BuilderCodec.builder(AbilityBlockingComponent.class, AbilityBlockingComponent::new)
            // Sources must be first: encoding it samples the clock and stages the rows.
            .append(new KeyedCodec<>("Sources", Codec.STRING_ARRAY),
                AbilityBlockingComponent::setSavedSources, AbilityBlockingComponent::savedSources)
            .documentation("Who placed each block — the name a refusal shows and the key that lifts it.").add()
            .append(new KeyedCodec<>("Filters", Codec.STRING_ARRAY),
                AbilityBlockingComponent::setSavedFilters, AbilityBlockingComponent::savedFilters)
            .documentation("What each block covers, as a canonical spelling: tags, then ability ids after a semicolon: @arcane.type.technique;Fire_Ball.").add()
            .append(new KeyedCodec<>("Left", Codec.FLOAT_ARRAY),
                AbilityBlockingComponent::setSavedLeft, AbilityBlockingComponent::savedLeft)
            .documentation("Seconds left at the moment of the save; 0 for a block held until something lifts it.").add()
            .append(new KeyedCodec<>("Only", Codec.INT_ARRAY),
                AbilityBlockingComponent::setSavedOnly, AbilityBlockingComponent::savedOnly)
            .documentation("1 when the filter is a permit list — everything NOT matching is refused.").add()
            // A scalar: a long array's zeroes get minimized to int32 on disk and strict decode rejects them.
            .append(new KeyedCodec<>("SavedAt", Codec.LONG),
                AbilityBlockingComponent::setSavedAt, AbilityBlockingComponent::savedAt)
            .documentation("Wall clock at the save, so time spent offline counts against every timed block.").add()
            .afterDecode(AbilityBlockingComponent::resolveDecoded)
            .build();

    @Override
    public Component<EntityStore> clone()
    {
        AbilityBlockingComponent copy = new AbilityBlockingComponent();
        // Shared: rows are immutable and writes replace the whole array.
        copy.rows = this.rows;
        copy.pending = this.pending;
        return copy;
    }

    @Override
    public String toString() {
        return "AbilityBlockingComponent{" + this.rows.length + " rows}";
    }
}
