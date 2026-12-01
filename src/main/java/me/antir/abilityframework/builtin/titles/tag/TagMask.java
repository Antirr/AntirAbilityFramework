package me.antir.abilityframework.builtin.titles.tag;

import javax.annotation.Nonnull;
import java.util.Collection;

/**
 * A {@code Set<Tag>} stored as a bit set over {@link Tag#id() tag ids}, so membership / intersection
 * / subset tests collapse to bitwise ops. This is the runtime representation behind every tag filter:
 * {@code AbilityLoadout.canAccept}, {@code Title.hasAllTags}, and AbilityEntity collision pairing all
 * reduce to {@link #intersects(TagMask)} / {@link #containsAll(TagMask)}.
 *
 * <p>Masks are only comparable within a single classloader's {@link Tag} intern table (ids are
 * per-process). All call sites that compare two masks live in the same domain, so this holds — see
 * the cross-classloader note on {@link Tag}.
 *
 * <p>Not thread-safe for concurrent mutation; build once at load time, then read.
 */
public final class TagMask
{
    private static final long[] EMPTY = new long[0];

    private long[] bits;

    /** An empty mask (contains no tags). */
    public TagMask() { this.bits = EMPTY; }

    /** A mask containing exactly the given tags. */
    public TagMask(@Nonnull Tag... tags)
    {
        this.bits = EMPTY;
        for (Tag t : tags) add(t);
    }

    /** A mask containing exactly the given tags. */
    public TagMask(@Nonnull Collection<? extends Tag> tags)
    {
        this.bits = EMPTY;
        for (Tag t : tags) add(t);
    }

    /** Adds {@code t} to this mask. */
    public void add(@Nonnull Tag t)
    {
        int id = t.id();
        int word = id >>> 6;
        ensureWords(word + 1);
        bits[word] |= 1L << id; // shift distance is masked to 63 by the JLS for long
    }

    /** Adds every tag of {@code other} to this mask. */
    public void addAll(@Nonnull TagMask other)
    {
        ensureWords(other.bits.length);
        for (int i = 0; i < other.bits.length; i++) bits[i] |= other.bits[i];
    }

    /**
     * Adds {@code t} <em>and all its ancestors</em> (see {@link Tag#selfAndAncestors()}). Use this on the
     * "has" side of a hierarchical match (an ability's categories, an entity's collision tags) so a query
     * for a parent tag matches via a single {@link #contains}/{@link #intersects}. The query side stays
     * literal — expanding it instead would over-match (a slot for {@code arcane:technique} must not be
     * satisfiable by a slot filter authored as {@code arcane:technique:lapse}).
     */
    public void addExpanded(@Nonnull Tag t)
    {
        addAll(t.selfAndAncestors());
    }

    /** An independent copy of this mask. */
    @Nonnull
    public TagMask copy()
    {
        TagMask m = new TagMask();
        m.addAll(this);
        return m;
    }

    /** Whether {@code t} is present. */
    public boolean contains(@Nonnull Tag t)
    {
        int id = t.id();
        int word = id >>> 6;
        return word < bits.length && (bits[word] & (1L << id)) != 0;
    }

    /** Whether this mask shares at least one tag with {@code other} (set intersection non-empty). */
    public boolean intersects(@Nonnull TagMask other)
    {
        int n = Math.min(bits.length, other.bits.length);
        for (int i = 0; i < n; i++)
            if ((bits[i] & other.bits[i]) != 0) return true;
        return false;
    }

    /** Whether this mask contains every tag in {@code other} (i.e. {@code other} ⊆ this). */
    public boolean containsAll(@Nonnull TagMask other)
    {
        for (int i = 0; i < other.bits.length; i++)
        {
            long ob = other.bits[i];
            if (ob == 0) continue;
            if (i >= bits.length || (bits[i] & ob) != ob) return false;
        }
        return true;
    }

    /** Whether this mask contains no tags. */
    public boolean isEmpty()
    {
        for (long b : bits) if (b != 0) return false;
        return true;
    }

    /** Number of tags in this mask. */
    public int cardinality()
    {
        int c = 0;
        for (long b : bits) c += Long.bitCount(b);
        return c;
    }

    /** The tags in this mask, in ascending id order. Allocates; use for display/iteration only. */
    @Nonnull
    public Tag[] toArray()
    {
        Tag[] out = new Tag[cardinality()];
        int n = 0;
        for (int w = 0; w < bits.length; w++)
        {
            long word = bits[w];
            while (word != 0)
            {
                int bit = Long.numberOfTrailingZeros(word);
                out[n++] = Tag.byId((w << 6) + bit);
                word &= word - 1;
            }
        }
        return out;
    }

    private void ensureWords(int n)
    {
        if (bits.length < n)
        {
            long[] grown = new long[n];
            System.arraycopy(bits, 0, grown, 0, bits.length);
            bits = grown;
        }
    }
}
