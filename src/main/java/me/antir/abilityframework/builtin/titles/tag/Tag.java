package me.antir.abilityframework.builtin.titles.tag;

import com.hypixel.hytale.assetstore.map.CaseInsensitiveHashStrategy;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.function.FunctionCodec;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenCustomHashMap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An interned symbolic label — the unified replacement for the three ad-hoc "tag/category as a raw
 * string" representations that used to live in {@code Title}, {@code AbilityEntityAsset} and
 * {@code IAbilityCategory}. See {@code docs/tag-interning-design.md}.
 *
 * <p><b>Home.</b> {@code Tag} lives in AntirTitles (the base plugin); other plugins reference it via
 * a {@code manifest.json} dependency on {@code me.antir:AntirTitles}, which is what makes the class
 * visible — and shared — across plugin classloaders.
 *
 * <p><b>Interning.</b> {@link #of(String)} returns exactly one canonical instance per distinct
 * (case-insensitive) name, carrying a stable dense {@code int} {@link #id()}. Because of that,
 * comparison is identity (<code>==</code>) and a <em>set</em> of tags becomes a {@link TagMask}
 * bit set whose membership/intersection/subset tests are bitwise ops. Authoring is unchanged: JSON
 * still holds {@code ["pvp","boss"]}; only the codec that reads those strings ({@link #ARRAY_CODEC})
 * changes.
 *
 * <p><b>Names.</b> The canonical name is the string as first interned. We follow the engine's
 * {@code PluginIdentifier} {@code namespace:key} convention (e.g. {@code "arcane:domain"}), though bare
 * names are accepted in open mode. Comparison is case-insensitive (matching the engine's
 * {@link CaseInsensitiveHashStrategy} intern table), so {@code Tag.of("Boss") == Tag.of("boss")}.
 *
 * <p><b>Cross-classloader safety net.</b> Identity equality is total because every plugin sees the
 * <em>same</em> loaded {@code Tag} class (one intern table) via the manifest dependency above. As a
 * defensive measure this class also overrides {@link #equals(Object)}/{@link #hashCode()} on the
 * canonical name, so {@code Set<Tag>}/{@code Map<Tag,…>} stay correct even if two classloaders ever
 * minted their own {@code Tag}; the {@code int} id / {@link TagMask} remain a within-classloader
 * accelerator only.
 *
 * <p><b>Persistence.</b> Dense ids are stable for the process lifetime only. Anything written to
 * disk MUST store {@link #name()}, never {@link #id()}.
 */
public final class Tag
{
    /** Canonical name -> dense id. Case-insensitive, matching the engine's asset lookup tables. */
    private static final Object2IntMap<String> ID =
            new Object2IntOpenCustomHashMap<>(CaseInsensitiveHashStrategy.getInstance());
    /** id -> Tag, for {@link #byId(int)} / {@link TagMask} reconstruction. */
    private static final ArrayList<Tag> BY_ID = new ArrayList<>();

    static
    {
        ID.defaultReturnValue(-1);
    }

    private final String name;
    private final int id;
    private final int hash; // case-insensitive, consistent with equals()

    // Optional descriptive metadata, late-bound by a declared Tag (asset or Tag.declare). Identity
    // (name/id) is immutable; only these display fields are set after interning. volatile for
    // publish-after-load visibility without synchronizing reads.
    private volatile String displayName;
    private volatile String iconPath;

    // Hierarchy, derived from the ':'-separated name and computed once at intern (see initHierarchy):
    // the immediate parent tag (e.g. arcane:technique:lapse -> arcane:technique -> arcane -> null) and an
    // inclusive ancestor mask {self, parent, grandparent, …}. The mask is the runtime accelerator for
    // "is this a descendant of X" — a tag's own bit AND every ancestor segment's bit. Volatile for
    // publish-after-intern visibility; set under the of() lock, never mutated again.
    private volatile Tag parent;
    private volatile TagMask selfAndAncestors;

    private Tag(String name, int id)
    {
        this.name = name;
        this.id = id;
        this.hash = name.toLowerCase(Locale.ROOT).hashCode();
    }

    /**
     * Resolves this tag's hierarchy. <b>Must be called only after this tag is registered in
     * {@link #BY_ID}</b> (interning the parent mints fresh ids, so computing it mid-construction would
     * steal this tag's id). A {@code ':'} splits segments; the parent is the name minus its last segment.
     */
    private void initHierarchy()
    {
        int cut = name.lastIndexOf(':');
        this.parent = (cut > 0) ? Tag.of(name.substring(0, cut)) : null;
        TagMask anc = new TagMask();
        anc.add(this);
        if (parent != null) anc.addAll(parent.selfAndAncestors);
        this.selfAndAncestors = anc;
    }

    /**
     * Returns the one canonical {@code Tag} for {@code name}, minting it on first sight. Interning
     * happens at asset-load time, not on a hot path, so the {@code synchronized} per-name cost is
     * paid once.
     */
    @Nonnull
    public static synchronized Tag of(@Nonnull String name)
    {
        int existing = ID.getInt(name);
        if (existing >= 0) return BY_ID.get(existing);
        int id = BY_ID.size();
        Tag t = new Tag(name, id);
        ID.put(name, id);
        BY_ID.add(t);
        t.initHierarchy(); // after registration: interning the parent now mints its own fresh id
        return t;
    }

    /**
     * Interns {@code name} under a {@code namespace}: a bare name gets the {@code namespace:} prefix
     * ({@code of("lapse","arcane")} → {@code arcane:lapse}), and a deeper path keeps its segments under it
     * ({@code of("technique:lapse","arcane")} → {@code arcane:technique:lapse}). A name already rooted at this
     * namespace is left as-is ({@code of("arcane:lapse","arcane")} → {@code arcane:lapse}). This is how a project
     * resolves the tags it authors without an alias table — the namespace is supplied at registration /
     * {@code materialize}, not baked into the JSON. {@code namespace} null/empty ⇒ {@link #of(String)}.
     */
    @Nonnull
    public static Tag of(@Nonnull String name, @Nullable String namespace)
    {
        if (namespace == null || namespace.isEmpty()) return of(name);
        int n = namespace.length();
        boolean rootedHere = name.length() > n && name.charAt(n) == ':'
                && name.regionMatches(true, 0, namespace, 0, n);
        if (rootedHere || name.equalsIgnoreCase(namespace)) return of(name);
        return of(namespace + ":" + name);
    }

    /** The interned tag for {@code id}, or {@code null} if no tag has that id yet. */
    public static synchronized Tag byId(int id)
    {
        return (id >= 0 && id < BY_ID.size()) ? BY_ID.get(id) : null;
    }

    /**
     * Declares a tag with optional display metadata — the code-side equivalent of a {@code Tag} JSON
     * asset (see {@link TagDefinition}). Interns {@code name} (or reuses it) and attaches
     * the metadata. Call at module setup, <b>before</b> the assets that reference the tag are read, so
     * metadata is present. Re-declaring the same name updates its metadata (last write wins).
     *
     * @return the canonical {@link Tag} for {@code name}.
     */
    @Nonnull
    public static synchronized Tag declare(@Nonnull String name, @Nullable String displayName,
                                           @Nullable String iconPath)
    {
        Tag t = of(name);
        if (displayName != null && !displayName.isEmpty()) t.displayName = displayName;
        if (iconPath != null && !iconPath.isEmpty()) t.iconPath = iconPath;
        return t;
    }

    /** Number of distinct tags interned so far (i.e. the exclusive upper bound of all ids). */
    public static synchronized int count()
    {
        return BY_ID.size();
    }

    // ======================== NAMESPACE REGISTRY ========================
    // Maps an asset PACK (by its engine pack name, e.g. "me.ben:ArcaneContent") to the namespace its JSON
    // tags resolve under, so bare authored names (e.g. "lapse") intern as "<namespace>:lapse". A project
    // registers its own pack at setup; the owning asset type looks up its pack via the asset map's
    // getAssetPack(key) post-load and resolves its tags with Tag.of(name, namespaceForPack(pack)).
    // (Pack NAME is the reliable per-plugin signal — file paths are merged under one root at runtime, so
    // path-based attribution does not work; the pack name does.)

    private static final Map<String, String> PACK_NS = new ConcurrentHashMap<>();

    /**
     * Registers that assets shipped by the pack {@code packName} (the engine pack id, e.g.
     * {@code "me.ben:ArcaneContent"}) author their tags in {@code namespace}. Call once at plugin setup
     * with the plugin's own pack name ({@code getIdentifier().toString()}); an addon may register its own
     * pack under another project's namespace to share its tags. No-op for empty inputs.
     */
    public static void registerNamespaceForPack(@Nullable String packName, @Nonnull String namespace)
    {
        if (packName == null || packName.isEmpty() || namespace.isEmpty()) return;
        PACK_NS.put(packName, namespace);
    }

    /** The namespace registered for {@code packName}, or {@code null} if that pack registered none. */
    @Nullable
    public static String namespaceForPack(@Nullable String packName)
    {
        return packName == null ? null : PACK_NS.get(packName);
    }

    /** Dense, process-stable id. Index into the bit set of a {@link TagMask}. Never persist this. */
    public int id() { return id; }

    /** The canonical (first-interned) name, e.g. {@code "arcane:domain"}. Persist this, never {@link #id()}. */
    @Nonnull
    public String name() { return name; }

    // ======================== HIERARCHY ========================
    // A ':'-separated name is a path: arcane:technique:lapse. The namespace is the root segment, the leaf
    // is the last segment, and each prefix (arcane, arcane:technique) is its own interned Tag. Membership /
    // "is a descendant of" reduce to the bit ops already on TagMask via the inclusive ancestor mask.

    /** Immediate parent tag (name minus its last {@code :} segment), or {@code null} for a root tag. */
    @Nullable
    public Tag parent() { return parent; }

    /** Root segment — the namespace (e.g. {@code "arcane"} for {@code "arcane:technique:lapse"}); the whole name if flat. */
    @Nonnull
    public String namespace()
    {
        int cut = name.indexOf(':');
        return cut > 0 ? name.substring(0, cut) : name;
    }

    /** Last segment (e.g. {@code "lapse"} for {@code "arcane:technique:lapse"}); the whole name if flat. */
    @Nonnull
    public String leaf()
    {
        int cut = name.lastIndexOf(':');
        return cut >= 0 ? name.substring(cut + 1) : name;
    }

    /**
     * This tag plus all its ancestors as a {@link TagMask} — the expansion used to make a tagged thing
     * answer ancestor queries. A thing tagged {@code arcane:technique:lapse} expands to
     * {@code {arcane:technique:lapse, arcane:technique, arcane}}, so a query for {@code arcane:technique} hits it
     * with one {@link TagMask#contains}. Shared, immutable after intern — do not mutate the returned mask.
     */
    @Nonnull
    public TagMask selfAndAncestors() { return selfAndAncestors; }

    /** Whether this tag is a strict descendant of {@code other} (i.e. {@code other} is a proper ancestor). */
    public boolean isDescendantOf(@Nonnull Tag other)
    {
        return this != other && selfAndAncestors.contains(other);
    }

    /** Human-facing label; the declared {@code DisplayName} if any, else falls back to {@link #name()}. */
    @Nonnull
    public String displayName() { return displayName != null ? displayName : name; }

    /** Declared icon path, or {@code null} if this tag has no declaration / no icon. */
    @Nullable
    public String iconPath() { return iconPath; }

    /** Whether this tag carries declared display metadata (via a {@code Tag} asset or {@link #declare}). */
    public boolean isDeclared() { return displayName != null || iconPath != null; }

    @Override
    @Nonnull
    public String toString() { return name; }

    @Override
    public boolean equals(Object o)
    {
        if (this == o) return true;
        if (!(o instanceof Tag t)) return false;
        // Identity is sufficient within one classloader; the name compare is the cross-loader net.
        return id == t.id || name.equalsIgnoreCase(t.name);
    }

    @Override
    public int hashCode() { return hash; }

    /**
     * JSON string &lt;-&gt; interned {@code Tag} — verbatim (no namespace resolution here). Namespacing is
     * applied <em>post-decode</em> by the owning asset type, which knows its pack (see
     * {@link #namespaceForPack}); the decode path can't see the source pack, so it interns the raw name.
     * {@link FunctionCodec} is engine-deprecated but the only string-mapping codec the engine ships.
     */
    @SuppressWarnings("deprecation")
    public static final Codec<Tag> CODEC = new FunctionCodec<>(Codec.STRING, Tag::of, Tag::toString);
    /** Codec for {@code Tag[]} — the {@code STRING_ARRAY} replacement at the authoring call sites. */
    public static final Codec<Tag[]> ARRAY_CODEC = new ArrayCodec<>(CODEC, Tag[]::new);
}
