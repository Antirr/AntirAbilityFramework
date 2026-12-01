package me.antir.abilityframework.data;

import com.hypixel.hytale.assetstore.AssetRegistry;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.function.IntConsumer;
import java.util.Map;

/**
 * An authored tag filter over the engine's ONE global tag space — usable against any asset, not
 * just abilities. Loadout bars, ability suppression, cooldown-by-tag, NPC sensors, forge recipes,
 * titles and skill gates all build one from spellings with {@link #of} or {@link #ofTagMap}, then
 * test it against a target's NATIVE interned set (the {@code AssetExtraInfo.Data} expansion that
 * every asset type already carries as a raw {@link IntSet}).
 *
 * <p>Interning is verbatim and case-SENSITIVE, all on
 * {@link AssetRegistry#getOrCreateTagIndex}, so every framework site agrees on one index per
 * spelling and a filter authored in one sub-plugin matches an asset tagged in another. This type
 * deliberately owns no intern table of its own — a parallel one would desynchronise from the
 * assets it is meant to test against.
 *
 * <h2>Minting versus looking up</h2>
 * The engine's {@code getOrCreateTagIndex} takes an EXCLUSIVE write lock on every call, existing
 * tag or not. {@code getTagIndex} takes a read lock and answers {@link #UNKNOWN} for a tag nobody
 * has minted. So:
 *
 * <ul>
 *   <li>{@link #intern(String)} mints. Call it at LOAD time — building a filter, linking an
 *       action, registering a bar.</li>
 *   <li>{@link #indexOf(String)} only looks up. Call it from anything that runs per tick or per
 *       entity; a tag no asset declares can never match, so failing to mint it costs nothing.</li>
 *   <li>{@link #has(int)} and {@link #containsAny(IntSet)} take no lock at all. These are the
 *       matching path — resolve the spelling to an index ONCE and keep the index.</li>
 * </ul>
 *
 * <h2>Never persist an index</h2>
 * Tag indexes are assigned in first-seen order and shift whenever the asset set changes. Persist
 * the NAMES and re-intern on load, the same rule that applies to every interned id in this
 * framework.
 */
public final class Tags
{
    /** A filter with no tags: matches nothing on {@link #containsAny}, everything as a gate. */
    public static final Tags EMPTY = new Tags(IntSets.EMPTY_SET);

    /** What {@link #indexOf} answers for a tag that has never been minted. */
    public static final int UNKNOWN = Integer.MIN_VALUE;

    private static final String[] NO_SPELLINGS = new String[0];

    /**
     * Best-effort index -> spelling, for diagnostics only. Populated when THIS class mints, so a
     * tag interned directly through the engine by another system shows as {@code #<index>}.
     * Never consulted on a matching path.
     */
    private static final Int2ObjectMap<String> NAMES = new Int2ObjectOpenHashMap<>();

    private final IntSet indexes;

    /**
     * A 64-bit summary of {@link #indexes}, one bit per {@code index & 63}. See {@link #bloom()}.
     * Computed once here because a filter is immutable, so the reject costs nothing to maintain.
     */
    private final long bloom;

    private Tags(IntSet indexes)
    {
        this.indexes = indexes;
        this.bloom = bloomOf(indexes);
    }

    // ======================== INTERNING ========================
    /**
     * The stable index for a tag spelling, MINTING one on first sight. Load-time only: the engine
     * takes a global write lock per call.
     */
    public static int intern(String tag)
    {
        int index = AssetRegistry.getOrCreateTagIndex(tag);
        synchronized (NAMES)
        {
            NAMES.putIfAbsent(index, tag);
        }
        return index;
    }

    /**
     * The index for a tag spelling WITHOUT minting one, or {@link #UNKNOWN}. Read-locked, so this
     * is the form anything running per tick should use — an unminted tag is one no asset declares,
     * which could not have matched anyway.
     */
    public static int indexOf(String tag) {
        return tag == null || tag.isEmpty() ? UNKNOWN : AssetRegistry.getTagIndex(tag);
    }

    /** The spelling behind an index, or {@code #<index>} when this class did not mint it. */
    public static String name(int tagIndex)
    {
        synchronized (NAMES)
        {
            String name = NAMES.get(tagIndex);
            return name != null ? name : "#" + tagIndex;
        }
    }

    // ======================== HIERARCHY ========================
    //
    // A dotted spelling is a PATH, and a declaration carries every prefix of it. So an ability
    // tagged "technique.cursed.reversal" also carries "technique.cursed" and "technique", and a
    // filter naming either of those matches it — without the filter enumerating a subtree it cannot
    // know the membership of, and without the ability restating its own ancestry.
    //
    // Expansion is on the DECLARING side and never on the filter side, which is the whole reason it
    // costs nothing: matching stays one index probe, and a bit table over matcher tags (TagBits)
    // still needs one bit for the prefix a matcher named rather than one per member of the subtree.
    // Expanding a filter too would invert the relation — a filter for "technique.cursed.reversal"
    // would gain "technique" and start accepting every technique in the game, which is the opposite
    // of narrowing and is unspellable to get back out of.

    /** The separator between segments of a hierarchical tag. */
    public static final char SEPARATOR = '.';

    /**
     * Interns {@code tag} and every dotted prefix of it into {@code set}. Load-time only — one
     * global write lock per segment.
     *
     * <p>Segments are taken verbatim, so a spelling with an empty segment ({@code "a..b"}) interns
     * the odd-looking prefix it literally names rather than being silently repaired: a tag is an
     * identifier, and quietly rewriting one makes an author's filter miss for a reason nothing
     * reports.
     */
    public static void expandInto(IntOpenHashSet set, @Nullable String tag)
    {
        if (tag == null || tag.isEmpty()) return;
        set.add(intern(tag));
        for (int at = tag.indexOf(SEPARATOR); at > 0; at = tag.indexOf(SEPARATOR, at + 1))
            set.add(intern(tag.substring(0, at)));
    }

    /**
     * Every spelling a declaration of {@code tag} carries — itself first, then each prefix from
     * longest to shortest. Allocates; for diagnostics and tooltips, not a matching path.
     */
    public static String[] prefixesOf(@Nullable String tag)
    {
        if (tag == null || tag.isEmpty()) return NO_SPELLINGS;
        int count = 1;
        for (int at = tag.indexOf(SEPARATOR); at > 0; at = tag.indexOf(SEPARATOR, at + 1)) count++;
        String[] out = new String[count];
        out[0] = tag;
        int next = 1;
        for (int at = tag.lastIndexOf(SEPARATOR); at > 0; at = tag.lastIndexOf(SEPARATOR, at - 1))
            out[next++] = tag.substring(0, at);
        return out;
    }

    // ======================== BUILDING ========================
    /** Interns authored tag spellings (verbatim) into a fresh filter; {@link #EMPTY} when none. */
    public static Tags of(@Nullable String... tags)
    {
        if (tags == null || tags.length == 0) return EMPTY;
        IntOpenHashSet set = new IntOpenHashSet(tags.length);
        for (String tag : tags)
        {
            if (tag != null && !tag.isEmpty()) set.add(intern(tag));
        }
        return set.isEmpty() ? EMPTY : new Tags(IntSets.unmodifiable(set));
    }

    /** Wraps an already-interned set — for callers holding a native asset tag set. */
    public static Tags ofIndexes(@Nullable IntSet indexes) {
        return indexes == null || indexes.isEmpty() ? EMPTY : new Tags(IntSets.unmodifiable(indexes));
    }

    /**
     * A filter over spellings that are ALREADY minted, without minting anything — the runtime form
     * of {@link #of}.
     *
     * <p>What a filter assembled while the server is running should use: a UI panel keying off a tag
     * the player picked, a command's {@code --tag=} argument, a query built once per menu open. A
     * spelling no asset has ever declared is dropped rather than minted, which is the same answer
     * matching would give it and costs a read lock instead of a global write lock.
     *
     * <p>Use {@link #of} instead at LOAD time, where minting is the point: a bar filter or a linked
     * action has to hold an index for a tag whose assets may load after it.
     */
    public static Tags lookup(@Nullable String... tags)
    {
        if (tags == null || tags.length == 0) return EMPTY;
        IntOpenHashSet set = new IntOpenHashSet(tags.length);
        for (String tag : tags)
        {
            int index = indexOf(tag);
            if (index != UNKNOWN) set.add(index);
        }
        return set.isEmpty() ? EMPTY : new Tags(IntSets.unmodifiable(set));
    }

    // ======================== PATHS ========================
    //
    // The gen-4 authoring form: a flat list of dotted paths, where the path IS what the engine's
    // key=value composite was. "arcane.output.lapse" pins lapse to the output axis exactly the way
    // "Output=Lapse" did, and it nests further than one level, which the composite never could.
    //
    // These are the only tag builders gen-4 uses. The ofTagMap family above stays for gen-3 and for
    // anything reading an engine asset's own key=value tag block; the two forms share one index
    // space, so they can never collide unless someone authors a path with an '=' in it.

    /** A FILTER over dotted paths, interned verbatim with no expansion. Load time. */
    public static Tags ofPaths(@Nullable Collection<String> paths) {
        return paths == null || paths.isEmpty() ? EMPTY : of(paths.toArray(NO_SPELLINGS));
    }

    /**
     * A DECLARATION over dotted paths: each path AND every prefix of it, interned bare.
     *
     * <p>{@code arcane.output.lapse} carries {@code arcane}, {@code arcane.output} and the full
     * path, so a filter naming any of those three matches it. Expansion is on the declaring side
     * only, which is what keeps matching to one index probe and keeps a narrow filter narrow: see
     * the hierarchy note above.
     */
    public static Tags ofPathsExpanded(@Nullable Collection<String> paths)
    {
        if (paths == null || paths.isEmpty()) return EMPTY;
        IntOpenHashSet set = new IntOpenHashSet(paths.size() * 2);
        for (String path : paths) expandInto(set, path);
        return set.isEmpty() ? EMPTY : new Tags(IntSets.unmodifiable(set));
    }

    /**
     * This filter plus another's tags. Allocates, so build a filter once and keep it rather than
     * unioning per frame.
     */
    public Tags plus(@Nullable Tags other)
    {
        if (other == null || other.isEmpty()) return this;
        if (this.indexes.isEmpty()) return other;
        IntOpenHashSet set = new IntOpenHashSet(this.indexes);
        set.addAll(other.indexes);
        return new Tags(IntSets.unmodifiable(set));
    }

    // ======================== BLOOM ========================
    //
    // A whole-collection reject, for anything holding MANY tag sets — a library's abilities, a
    // loadout's slots. Each set folds to one long, the collection ORs them together, and a filter
    // that shares no bit with that union cannot match any member: one AND rejects the whole sweep
    // without touching a single set. False positives fall through to the real containsAny, so the
    // bloom is only ever an optimisation and never an answer.

    /** The bit an interned index folds to. {@link #UNKNOWN} folds to nothing. */
    public static long bit(int tagIndex) {
        return tagIndex == UNKNOWN ? 0L : 1L << (tagIndex & 63);
    }

    /** The folded summary of a native interned tag set. */
    public static long bloomOf(@Nullable IntSet indexes)
    {
        if (indexes == null || indexes.isEmpty()) return 0L;
        long bloom = 0L;
        for (IntIterator it = indexes.iterator(); it.hasNext(); )
            bloom |= bit(it.nextInt());
        return bloom;
    }

    /** This filter's folded summary. */
    public long bloom() {
        return this.bloom;
    }

    /**
     * Whether a collection whose sets fold to {@code bloom} could hold ANY of this filter's tags.
     * False is certain; true still has to be confirmed with {@link #containsAny}.
     */
    public boolean mayMatchAny(long bloom) {
        return (this.bloom & bloom) != 0L;
    }

    /**
     * Whether ONE set folding to {@code bloom} could carry EVERY tag in this filter. A tag of this
     * filter whose bit is absent is certainly absent from the set itself.
     */
    public boolean mayMatchAll(long bloom) {
        return (this.bloom & ~bloom) == 0L;
    }

    /**
     * Builds a filter from a native-style tag map (e.g. {@code {"Ability": ["Technique"]}}),
     * the SAME shape an asset's "Tags" block uses — so authored filters and asset tags are written
     * identically. Interns each VALUE and each {@code "key=value"} composite (matching the engine's
     * {@code AssetExtraInfo.Data.putTags} expansion), but deliberately NOT the bare category keys:
     * those are shared across every asset of a type, so matching on a bare key would hit all of
     * them. Matching therefore keys off the specific value or the composite.
     */
    public static Tags ofTagMap(@Nullable Map<String, String[]> tags) {
        return ofTagMap(tags, false, false);
    }

    /**
     * As {@link #ofTagMap}, but interning ONLY the {@code "key=value"} composites — so a filter
     * matches an asset that declared the value under THAT category and no other.
     *
     * <p>The difference is whether a category is a namespace or a hint. {@code ofTagMap} treats the
     * key as a hint: {@code {"Output": ["Lapse"]}} also accepts an asset tagged {@code Type: ["Lapse"]},
     * because the bare value is interned too. That is right where categories are loose labels over one
     * vocabulary, and wrong wherever two categories are genuinely different axes that may reuse a
     * spelling — there the loose form silently accepts the wrong axis, and no amount of care in the
     * filter can exclude it, because the bare value it interned is the same index either way.
     */
    public static Tags ofTagMapExact(@Nullable Map<String, String[]> tags) {
        return ofTagMap(tags, true, false);
    }

    /**
     * As {@link #ofTagMap}, but treating each dotted value as a PATH and carrying every prefix of
     * it — both bare and composite. A value of {@code "technique.cursed.reversal"} under key
     * {@code "Ability"} therefore interns six spellings: the three bare prefixes and the three
     * {@code Ability=} composites.
     *
     * <p>The form a DECLARATION uses — an asset saying what it is. A filter stays on
     * {@link #ofTagMap}: see the hierarchy note above for why expanding both sides would widen
     * rather than narrow.
     */
    public static Tags ofTagMapExpanded(@Nullable Map<String, String[]> tags) {
        return ofTagMap(tags, false, true);
    }

    private static Tags ofTagMap(@Nullable Map<String, String[]> tags, boolean exact, boolean expand)
    {
        if (tags == null || tags.isEmpty()) return EMPTY;
        IntOpenHashSet set = new IntOpenHashSet();
        for (Map.Entry<String, String[]> entry : tags.entrySet())
        {
            String key = entry.getKey();
            String[] values = entry.getValue();
            if (key == null || values == null) continue;
            for (String value : values)
            {
                if (value == null || value.isEmpty()) continue;
                if (expand)
                {
                    // Both axes get the ancestry: a filter may address the value on its own or
                    // pinned to the category it was declared under, and a prefix has to be
                    // addressable either way or the composite form silently loses the hierarchy.
                    for (String prefix : prefixesOf(value))
                    {
                        if (!exact) set.add(intern(prefix));
                        set.add(intern(composite(key, prefix)));
                    }
                    continue;
                }
                if (!exact) set.add(intern(value));
                set.add(intern(composite(key, value)));
            }
        }
        return set.isEmpty() ? EMPTY : new Tags(IntSets.unmodifiable(set));
    }

    /**
     * One {@code key=value} pair as the engine's {@code AssetExtraInfo.Data.putTags} spells it. The
     * only place that separator is written, so a filter built here can never drift from the composite
     * an asset's own tag block expanded to.
     */
    public static String composite(String key, String value) {
        return key + "=" + value;
    }

    /**
     * A tag map's composites, flattened — the spellings {@link #ofTagMapExact} matches on, for a
     * tooltip or a command to restate a filter with.
     */
    public static String[] spellingsOf(@Nullable Map<String, String[]> tags)
    {
        if (tags == null || tags.isEmpty()) return NO_SPELLINGS;

        int count = 0;
        for (String[] values : tags.values())
        {
            if (values == null) continue;
            for (String value : values)
            {
                if (value != null && !value.isEmpty()) count++;
            }
        }
        if (count == 0) return NO_SPELLINGS;

        String[] spellings = new String[count];
        int at = 0;
        for (Map.Entry<String, String[]> entry : tags.entrySet())
        {
            String[] values = entry.getValue();
            if (entry.getKey() == null || values == null) continue;
            for (String value : values)
            {
                if (value != null && !value.isEmpty()) spellings[at++] = composite(entry.getKey(), value);
            }
        }
        return at == spellings.length ? spellings : java.util.Arrays.copyOf(spellings, at);
    }

    // ======================== MATCHING ========================
    public boolean isEmpty() {
        return this.indexes.isEmpty();
    }

    public int size() {
        return this.indexes.size();
    }

    /** The raw interned set, for callers that must hand one to the engine or to {@link #containsAny}. */
    public IntSet indexes() {
        return this.indexes;
    }

    /** Whether this filter carries the given interned index. Lock-free — the matching path. */
    public boolean has(int tagIndex) {
        return this.indexes.contains(tagIndex);
    }

    /**
     * Whether this filter carries the given spelling. Looks up without minting, so an unknown tag
     * answers false rather than taking a write lock to mint something that cannot match.
     */
    public boolean has(String tag)
    {
        int index = indexOf(tag);
        return index != UNKNOWN && this.indexes.contains(index);
    }

    /**
     * Whether this filter shares ANY tag with a target's native interned set (OR overlap).
     * Iterates the smaller side and probes the larger — O(min size), allocation-free.
     */
    public boolean containsAny(@Nullable IntSet other)
    {
        if (other == null || this.indexes.isEmpty() || other.isEmpty()) return false;
        IntSet small = this.indexes.size() <= other.size() ? this.indexes : other;
        IntSet large = small == this.indexes ? other : this.indexes;
        for (IntIterator it = small.iterator(); it.hasNext(); )
        {
            if (large.contains(it.nextInt())) return true;
        }
        return false;
    }

    /** Whether a target's native set carries EVERY tag in this filter (AND requirement). */
    public boolean containedBy(@Nullable IntSet other)
    {
        if (this.indexes.isEmpty()) return true;
        if (other == null || other.isEmpty()) return false;
        for (IntIterator it = this.indexes.iterator(); it.hasNext(); )
        {
            if (!other.contains(it.nextInt())) return false;
        }
        return true;
    }

    /** Every interned index in this filter, in set order. Allocation-free. */
    public void forEach(IntConsumer action)
    {
        for (IntIterator it = this.indexes.iterator(); it.hasNext(); )
            action.accept(it.nextInt());
    }

    /**
     * This filter's spellings, best-effort. Allocates and consults the diagnostic name table, so
     * this is for a tooltip or a listing — a tag minted straight through the engine by another
     * system reads as {@code #<index>}.
     */
    public String[] names()
    {
        if (this.indexes.isEmpty()) return NO_SPELLINGS;
        String[] out = new String[this.indexes.size()];
        int at = 0;
        for (IntIterator it = this.indexes.iterator(); it.hasNext(); )
            out[at++] = name(it.nextInt());
        return out;
    }

    // ======================== DIAGNOSTICS ========================
    /** Allocates. Inspect commands, link errors and tooltips only — never a matching path. */
    public static String describe(@Nullable IntSet indexes)
    {
        if (indexes == null || indexes.isEmpty()) return "(none)";
        StringBuilder out = new StringBuilder();
        for (IntIterator it = indexes.iterator(); it.hasNext(); )
        {
            if (out.length() > 0) out.append('|');
            out.append(name(it.nextInt()));
        }
        return out.toString();
    }

    @Override
    public String toString() {
        return "Tags[" + describe(this.indexes) + "]";
    }
}
