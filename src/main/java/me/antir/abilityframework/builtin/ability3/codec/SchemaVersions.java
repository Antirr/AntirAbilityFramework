package me.antir.abilityframework.builtin.ability3.codec;

/**
 * Persisted-schema versions for the framework's saved components — one number per component,
 * bumped whenever its stored shape changes in a way a load must react to.
 *
 * <h2>Why</h2>
 * Before this, saved shape changes were handled by SNIFFING: {@code AbilityLoadout} decided it
 * was reading an old save because a legacy field happened to be non-null, and {@code AbilityLoadout}
 * repaired mismatched array lengths defensively. That works exactly until a field is removed or
 * reused, at which point old saves silently decode as garbage. A version number makes the
 * question "what shape is this document" answerable instead of guessable.
 *
 * <h2>Version 0 is sacred</h2>
 * Every document written before versioning was switched on has NO {@code Version} key, and the
 * engine decodes a missing key as {@code 0}. So {@code *_MIN} is 0 for every component here and
 * must stay that way: raising it would make the engine throw on a legacy document, which means
 * a player's save fails to load. The framework has already been burned once by a codec that
 * rejected real saved data (see {@code LenientLongArrayCodec}) — do not repeat it.
 *
 * <h2>Downgrades are not supported</h2>
 * The engine throws when a document's version is HIGHER than the codec's. Loading a world with
 * an older build than the one that saved it will fail loudly rather than silently dropping the
 * fields it does not understand — the right trade for player data, but worth knowing before
 * rolling a server back.
 *
 * <h2>Bumping a version</h2>
 * <ol>
 *   <li>Increment the component's {@code _CURRENT} here.</li>
 *   <li>Add a step to that component's {@link SchemaMigration} chain upgrading from the
 *       version below it. Steps run in order, so each one only has to know about its own hop.</li>
 *   <li>If a FIELD is only present in some versions, give it
 *       {@code .setVersionRange(min, max)} so the engine skips it outside that window.</li>
 * </ol>
 */
public final class SchemaVersions
{
    private SchemaVersions() {}

    /** Documents with no {@code Version} key — everything written before versioning existed. */
    public static final int LEGACY_UNVERSIONED = 0;

    // ==================== AbilityBook (DELETED — kept so later version numbers do not shift) ====================
    /** Accepts unversioned saves; never raise this. */
    public static final int BOOK_MIN = LEGACY_UNVERSIONED;
    /**
     * v1: first versioned shape. Identical on disk to the legacy shape — the bump exists to
     * stamp a version onto documents from now on, so the NEXT change has something to migrate from.
     */
    public static final int BOOK_CURRENT = 1;

    // ======================== AbilityLoadout ========================
    public static final int LOADOUT_MIN = LEGACY_UNVERSIONED;
    /**
     * v1: bars hold book-slot ints. Version 0 documents may still hold the pre-bar
     * {@code Slots}/{@code Active} id-based layout, converted by the v0→v1 migration step.
     */
    public static final int LOADOUT_CURRENT = 1;

    // ======================== AbilityData ========================
    public static final int DATA_MIN = LEGACY_UNVERSIONED;
    /** v1: first versioned shape (see {@link #BOOK_CURRENT}). */
    public static final int DATA_CURRENT = 1;
}
