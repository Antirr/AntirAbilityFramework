package me.antir.abilityframework.builtin.ability.data.values;

import com.hypixel.hytale.logger.HytaleLogger;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.data.Tags;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * A 64-bit projection of the engine's tag space, holding only tags that modifier matchers name, so
 * per-target tag tests avoid an {@link IntSet} probe. A {@link Value}'s mask is its asset tags
 * projected onto the same table.
 *
 * <ul>
 * <li>A tag that cannot get a bit (table full, or first named after {@link #seal}) is reported and
 *     its matcher falls back to the {@link IntSet} path in {@link FieldMatcher}.</li>
 * <li><b>Never persist a mask.</b> Bits are assigned in first-seen order. Persist tag names.</li>
 * </ul>
 */
public final class TagBits
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public static final int MAX_BITS = Long.SIZE;
    /** The unconstrained mask: matches every value, as both an ALL and an ANY requirement. */
    public static final long ANY = 0L;
    public static final int UNPROJECTED = -1;

    private static final Int2IntMap ENGINE_TO_BIT = new Int2IntOpenHashMap();
    private static final int[] BIT_TO_ENGINE = new int[MAX_BITS];
    private static int assigned;

    /** Linked tagged values, so {@link #reproject} can refresh masks computed before a later bit. */
    private static final List<Value> WATCHED = new ArrayList<>();

    /** Set after asset load: a bit assigned later would be missing from already-linked values. */
    private static boolean sealed;

    static
    {
        ENGINE_TO_BIT.defaultReturnValue(UNPROJECTED);
    }

    private TagBits() {}

    // ======================== PROJECTION ========================
    /** The bit for a tag, assigning one on first sight, or {@link #UNPROJECTED}. Link time only. */
    public static synchronized int project(String tag)
    {
        int engineIndex = Tags.intern(tag);
        int existing = ENGINE_TO_BIT.get(engineIndex);
        if (existing != UNPROJECTED) return existing;

        if (sealed)
        {
            // A runtime-granted matcher naming a new tag; linked masks cannot gain the bit now.
            LOGGER.atInfo().log("tag '%s' was first named after asset load; that matcher takes the"
                + " IntSet match path", tag);
            return UNPROJECTED;
        }

        if (assigned >= MAX_BITS)
        {
            LOGGER.atWarning().log("ability tag projection full (%d bits); '%s' falls back to the"
                + " IntSet match path. Consolidate matcher tags or widen TagBits.", MAX_BITS, tag);
            return UNPROJECTED;
        }
        int bit = assigned++;
        ENGINE_TO_BIT.put(engineIndex, bit);
        BIT_TO_ENGINE[bit] = engineIndex;
        return bit;
    }

    /**
     * Projects a matcher's tags, assigning bits as needed. On any failure returns {@link #ANY} and
     * sets {@code failed[0]}, telling the linker to use the {@link IntSet} path.
     */
    public static synchronized long projectAll(@Nullable String[] tags, boolean[] failed)
    {
        failed[0] = false;
        if (tags == null || tags.length == 0) return ANY;

        long mask = ANY;
        for (String tag : tags)
        {
            if (tag == null || tag.isEmpty()) continue;
            int bit = project(tag);
            if (bit == UNPROJECTED)
            {
                failed[0] = true;
                return ANY;
            }
            mask |= 1L << bit;
        }
        return mask;
    }

    /** Projects a value's native tags onto already-claimed bits. Assigns nothing. */
    public static synchronized long of(@Nullable IntSet engineTagIndexes)
    {
        if (engineTagIndexes == null || engineTagIndexes.isEmpty()) return ANY;
        long mask = ANY;
        for (IntIterator it = engineTagIndexes.iterator(); it.hasNext(); )
        {
            int bit = ENGINE_TO_BIT.get(it.nextInt());
            if (bit != UNPROJECTED) mask |= 1L << bit;
        }
        return mask;
    }

    // ======================== COHERENCE ========================
    /** Registers a tagged value for {@link #reproject}. Link time only. */
    public static synchronized void watch(Value value)
    {
        if (value == null) return;
        IntSet native_ = value.nativeTags();
        if (native_ == null || native_.isEmpty()) return;
        WATCHED.add(value);
    }

    /**
     * Re-runs {@link #of} over every watched value. Called once at the end of asset load, so load
     * order between the tagged ability and the matching one does not matter.
     */
    public static synchronized void reproject()
    {
        for (Value value : WATCHED)
            value.retag(of(value.nativeTags()));
    }

    /**
     * Reopens the table for a load and drops the watch list. Bit assignments survive: live
     * {@code ValueOverridesComponent} entries hold masks projected against them.
     */
    public static synchronized void beginLoad()
    {
        WATCHED.clear();
        sealed = false;
    }

    /** Stops assignment. Call after {@link #reproject}, once asset load is done. */
    public static synchronized void seal() {
        sealed = true;
    }

    // ======================== DIAGNOSTICS ========================
    public static synchronized String describe(long mask)
    {
        if (mask == ANY) return "(any)";
        StringBuilder out = new StringBuilder();
        for (int bit = 0; bit < assigned; bit++)
        {
            if ((mask & (1L << bit)) == 0L) continue;
            if (out.length() > 0) out.append('|');
            out.append(Tags.name(BIT_TO_ENGINE[bit]));
        }
        return out.length() > 0 ? out.toString() : "(any)";
    }
}
