package me.antir.abilityframework.builtin.ability.data.values;

import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.data.Tags;

import javax.annotation.Nullable;

/**
 * What a modifier tests a {@link Value} against: a wildcardable packed field path ({@link FieldPath})
 * plus optional tag requirements projected to bits ({@link TagBits}). Immutable, built once at link.
 *
 * <p>The {@link IntSet} fallback covers a tag the 64-bit projection cannot hold (it arrived after the
 * bits were spoken for). Chosen at link, so it is never a silent non-match.
 */
public final class FieldMatcher
{
    /** The concrete segments this matcher pins, zeroed where it wildcards. */
    public final long path;
    /** Which segments must match; a wildcarded segment contributes no bits. */
    public final long mask;
    /** Every one of these tags must be present. {@link TagBits#ANY} = no requirement. */
    public final long tagsAll;
    /** At least one of these must be present. {@link TagBits#ANY} = no requirement. */
    public final long tagsAny;
    /** Set only when the projection could not serve these tags; the native set is probed instead. */
    @Nullable
    private final Tags tagsAllFallback;
    @Nullable
    private final Tags tagsAnyFallback;

    private FieldMatcher(long path, long mask, long tagsAll, long tagsAny,
                         @Nullable Tags tagsAllFallback, @Nullable Tags tagsAnyFallback)
    {
        this.path = path;
        this.mask = mask;
        this.tagsAll = tagsAll;
        this.tagsAny = tagsAny;
        this.tagsAllFallback = tagsAllFallback;
        this.tagsAnyFallback = tagsAnyFallback;
    }

    // ======================== LINKING ========================
    /** Compiles an authored {@code Match} path; null (with the reason recorded) when it will not parse. */
    @Nullable
    public static FieldMatcher compile(@Nullable String authoredPath, @Nullable String[] allTags,
                                       @Nullable String[] anyTags, ValueLink link)
    {
        long[] parsed = new long[2];
        if (!FieldPath.parse(authoredPath, link, parsed)) return null;

        boolean[] failed = new boolean[1];
        long all = TagBits.projectAll(allTags, failed);
        Tags allFallback = failed[0] ? Tags.of(allTags) : null;

        long any = TagBits.projectAll(anyTags, failed);
        Tags anyFallback = failed[0] ? Tags.of(anyTags) : null;

        return new FieldMatcher(parsed[0], parsed[1], all, any, allFallback, anyFallback);
    }

    /** Whether this matcher pins a specific field, which decides whether it can ride the bloom. */
    public boolean constrainsField() {
        return (this.mask & FieldPath.FIELD_MASK) != 0L;
    }

    // ======================== MATCHING ========================
    /** Hot path. {@code nativeTags} is only read by a fallback matcher. */
    public boolean matches(long valuePath, long valueTags, @Nullable IntSet nativeTags)
    {
        if ((valuePath & this.mask) != this.path) return false;

        if (this.tagsAllFallback != null)
        {
            if (!this.tagsAllFallback.containedBy(nativeTags)) return false;
        }
        else if ((valueTags & this.tagsAll) != this.tagsAll)
        {
            return false;
        }

        if (this.tagsAnyFallback != null) return this.tagsAnyFallback.containsAny(nativeTags);
        return this.tagsAny == TagBits.ANY || (valueTags & this.tagsAny) != 0L;
    }

    @Override
    public String toString()
    {
        StringBuilder out = new StringBuilder(FieldPath.describe(this.path, this.mask));
        if (this.tagsAll != TagBits.ANY) out.append(" all:").append(TagBits.describe(this.tagsAll));
        if (this.tagsAny != TagBits.ANY) out.append(" any:").append(TagBits.describe(this.tagsAny));
        if (this.tagsAllFallback != null || this.tagsAnyFallback != null) out.append(" (IntSet fallback)");
        return out.toString();
    }
}
