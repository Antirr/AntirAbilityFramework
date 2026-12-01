package me.antir.abilityframework.builtin.ability.data.registry;

import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityModAsset;
import me.antir.abilityframework.builtin.ability.data.asset.BundleAsset;
import me.antir.abilityframework.builtin.ability.data.asset.ConstructAsset;
import me.antir.abilityframework.builtin.ability.data.asset.InputPolicyAsset;
import me.antir.abilityframework.builtin.ability.data.asset.MarkerAsset;
import me.antir.abilityframework.builtin.ability.data.asset.ReactionAsset;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.data.asset.DocumentAsset;
import org.bson.BsonDocument;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Every definition document the framework knows of, keyed by id, whether it came from a file, an item
 * or plugin code.
 *
 * <ul>
 * <li>Precedence is {@link Source} order: FILE beats ITEM beats CODE. Every shadowing is logged per
 *     compile.</li>
 * <li>An owner token lets {@link #undefineAll} drop everything one pass declared (e.g. the item pass
 *     after an item is deleted) without touching other entries.</li>
 * <li>Declaring only records. Compiling happens on the store's load event, because the compiler
 *     interns asset indices that do not exist yet during plugin setup; this table carries declarations
 *     across hot reloads.</li>
 * <li>Bodies stay pristine: {@link #all} mints fresh assets and never writes a resolved body back,
 *     since a {@code Parent} merge with {@code "Key+"} splices is not idempotent.</li>
 * </ul>
 */
public final class DefinitionsRegistry<A extends DocumentAsset>
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final int MAX_PARENT_DEPTH = 8;

    /**
     * In precedence order: the first constant wins a contested id. {@code FILE} is store-loaded,
     * {@code ITEM} inline in an item's JSON, {@code CODE} built by a plugin in Java.
     */
    public enum Source
    {
        FILE,
        ITEM,
        CODE
    }

    public static final DefinitionsRegistry<AbilityAsset> ABILITIES =
        new DefinitionsRegistry<>("ability", AbilityAsset::new);
    public static final DefinitionsRegistry<AbilityModAsset> MODS =
        new DefinitionsRegistry<>("mod", AbilityModAsset::new);
    public static final DefinitionsRegistry<BundleAsset> BUNDLES =
        new DefinitionsRegistry<>("bundle", BundleAsset::new);
    public static final DefinitionsRegistry<ConstructAsset> CONSTRUCTS =
        new DefinitionsRegistry<>("construct", ConstructAsset::new);
    public static final DefinitionsRegistry<MarkerAsset> MARKERS =
        new DefinitionsRegistry<>("marker", MarkerAsset::new);
    public static final DefinitionsRegistry<ReactionAsset> REACTIONS =
        new DefinitionsRegistry<>("reaction", ReactionAsset::new);
    public static final DefinitionsRegistry<InputPolicyAsset> INPUT_POLICIES =
        new DefinitionsRegistry<>("input policy", InputPolicyAsset::new);

    private record Def(BsonDocument body, @Nullable String owner) {}

    private final String kind;
    private final Supplier<A> factory;

    /** The store's own asset instances (their {@code Parent} chain already merged by the codec). */
    private volatile Map<String, A> files = Map.of();

    /** Concurrent: declarations may come from several threads while {@link #all} runs on the store's. */
    private final Map<String, Def> items = new ConcurrentHashMap<>();
    private final Map<String, Def> code = new ConcurrentHashMap<>();

    private volatile Map<String, A> published = Map.of();

    private DefinitionsRegistry(String kind, Supplier<A> factory)
    {
        this.kind = kind;
        this.factory = factory;
    }

    // ======================== DECLARING ========================
    /**
     * Replaces any previous declaration of the id from the same source; a higher tier still wins. The
     * document is not copied: do not mutate it afterwards, every reload re-reads it.
     *
     * @param owner token for {@link #undefineAll}, or null
     * @return whether this replaced an existing declaration
     */
    public boolean define(String id, @Nullable BsonDocument body, Source source, @Nullable String owner)
    {
        if (id == null || id.isEmpty()) throw new IllegalArgumentException("a " + this.kind + " definition needs an id");
        if (source == Source.FILE)
        {
            throw new IllegalArgumentException("the FILE tier is installed wholesale by the store's load"
                + " event, not declared one at a time: see installFiles");
        }

        return tier(source).put(id, new Def(body != null ? body : new BsonDocument(), owner)) != null;
    }

    /** @return how many were dropped */
    public int undefineAll(@Nullable String owner)
    {
        if (owner == null) return 0;

        int dropped = 0;
        for (Map<String, Def> tier : List.of(this.items, this.code))
        {
            for (Map.Entry<String, Def> entry : tier.entrySet())
            {
                if (owner.equals(entry.getValue().owner()) && tier.remove(entry.getKey(), entry.getValue())) dropped++;
            }
        }
        return dropped;
    }

    /** Replaces the whole FILE tier. Called from the store's load event, before the compile. */
    public void installFiles(@Nullable Collection<A> fromStore)
    {
        if (fromStore == null || fromStore.isEmpty())
        {
            this.files = Map.of();
            return;
        }

        Map<String, A> table = new LinkedHashMap<>(Math.max(16, fromStore.size()));
        for (A asset : fromStore)
        {
            if (asset == null || asset.getId() == null || asset.getId().isEmpty()) continue;
            table.put(asset.getId(), asset);
        }
        this.files = table;
    }

    public boolean isDefined(@Nullable String id) {
        return id != null && (this.files.containsKey(id) || this.items.containsKey(id) || this.code.containsKey(id));
    }

    private Map<String, Def> tier(Source source) {
        return source == Source.ITEM ? this.items : this.code;
    }

    // ======================== THE COMPILE VIEW ========================
    /**
     * One definition per id: the winning tier's body with its {@code Parent} applied. Returns the file
     * tier unchanged when nothing else is declared.
     */
    public Collection<A> all()
    {
        Map<String, A> fromStore = this.files;
        if (this.items.isEmpty() && this.code.isEmpty())
        {
            this.published = fromStore;
            return fromStore.values();
        }

        // Snapshot the concurrent tiers so a Parent chain resolves against a stable view.
        Map<String, Def> declared = new LinkedHashMap<>(this.items);
        for (Map.Entry<String, Def> entry : this.code.entrySet())
        {
            if (declared.putIfAbsent(entry.getKey(), entry.getValue()) != null)
            {
                LOGGER.atInfo().log("ability: code %s '%s' is shadowed by an item declaring the same id,"
                    + " the item wins", this.kind, entry.getKey());
            }
        }

        Map<String, BsonDocument> resolved = new LinkedHashMap<>();
        Map<String, A> out = new LinkedHashMap<>(fromStore);
        for (Map.Entry<String, Def> entry : declared.entrySet())
        {
            String id = entry.getKey();
            if (fromStore.containsKey(id))
            {
                LOGGER.atInfo().log("ability: %s '%s' is shadowed by a file of the same id, the file wins",
                    this.kind, id);
                continue;
            }

            A asset = this.factory.get();
            asset.setId(id);
            asset.setBody(resolve(id, declared, fromStore, resolved, new ArrayList<>()));
            out.put(id, asset);
        }

        this.published = out;
        return out.values();
    }

    /**
     * The document an id compiled from, {@code Parent} applied, or null. Use this rather than the asset
     * store, which never sees item- or code-declared definitions.
     *
     * <p>Falls back to the file tier before the first {@link #all} has run. That cannot mask a real
     * answer ({@code files} is always a subset of {@code published}), and file bodies are already
     * merged at decode.
     */
    @Nullable
    public A definitionOf(@Nullable String id)
    {
        if (id == null) return null;

        A declared = this.published.get(id);
        return declared != null ? declared : this.files.get(id);
    }

    /**
     * A declared document with its {@code Parent} applied, memoised. Needed because item and code
     * documents skip the codec's decode-time inheritance. A file parent is terminal (already merged).
     */
    private BsonDocument resolve(String id, Map<String, Def> declared, Map<String, A> fromStore,
                                 Map<String, BsonDocument> resolved, List<String> chain)
    {
        BsonDocument memo = resolved.get(id);
        if (memo != null) return memo;

        Def def = declared.get(id);
        if (def == null) return new BsonDocument();

        BsonDocument body = def.body();
        String parentId = Bson.str(body, "Parent", "");
        if (parentId == null || parentId.isEmpty())
        {
            resolved.put(id, body);
            return body;
        }

        if (chain.contains(id))
        {
            LOGGER.atWarning().log("ability: %s '%s' inherits itself, through %s, so the Parent is ignored",
                this.kind, id, String.join(" -> ", chain));
            resolved.put(id, body);
            return body;
        }
        if (chain.size() >= MAX_PARENT_DEPTH)
        {
            LOGGER.atWarning().log("ability: %s '%s' is nested more than %d parents deep, so the Parent is ignored",
                this.kind, id, MAX_PARENT_DEPTH);
            resolved.put(id, body);
            return body;
        }

        BsonDocument parentBody;
        A stored = fromStore.get(parentId);
        if (stored != null)
        {
            parentBody = stored.getBody();
        }
        else if (declared.containsKey(parentId))
        {
            chain.add(id);
            parentBody = resolve(parentId, declared, fromStore, resolved, chain);
            chain.remove(chain.size() - 1);
        }
        else
        {
            LOGGER.atWarning().log("ability: %s '%s' names Parent '%s', which is neither a loaded file nor"
                + " another declared %s, so nothing is inherited", this.kind, id, parentId, this.kind);
            resolved.put(id, body);
            return body;
        }

        // Same merge a file gets. Abstract and Parent are not inherited (as in AbilityAssetCodec).
        BsonDocument merged = Bson.merge(parentBody, body);
        if (!body.containsKey("Abstract")) merged.remove("Abstract");
        merged.remove("Parent");

        resolved.put(id, merged);
        return merged;
    }
}
