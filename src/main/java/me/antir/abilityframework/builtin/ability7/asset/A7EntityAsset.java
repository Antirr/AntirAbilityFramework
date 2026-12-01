package me.antir.abilityframework.builtin.ability7.asset;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.codec.AssetBuilderCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * An owned entity (D9). It says what it is with one body key ({@code Model}, {@code Npc} or
 * {@code Projectile}; none for a pure area such as a domain), then what it does. {@code Motion},
 * {@code Every} and {@code On} at the top apply in every state; a state adds its own or removes one
 * with {@code null}.
 *
 * <pre>
 * { "Labels": ["Construct", "Blue"], "Lifetime": "Life",
 *   "Params": { "Damage": 10, "Radius": 3, "Life": 4 }, "Vars": { "Charge": 0 },
 *   "Model": { "Asset": "Fireball", "Scale": "0.6 + 0.15 * Charge" },
 *   "Every": { "0.5": [ ... ] },
 *   "On": { "Launch": [ { "SetState": "Launched" } ] },
 *   "DefaultState": "Held",
 *   "States": { "Held": { "Motion": { "Follow": { "Distance": 3 } } },
 *               "Launched": { "Motion": { "Travel": { "Speed": 22 } }, "Every": { "0.5": null } } },
 *   "Components": { "Clash": { ... } },
 *   "OnSpawn": [ ... ], "OnEnd": { "Expired": [ ... ], "Any": [ ... ] } }
 * </pre>
 * Caps live with the {@code Spawn} that makes it (default one per owner per entity id).
 */
public class A7EntityAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, A7EntityAsset>>
{
    public static final String PATH = "Ability7/Entities";

    @Nonnull
    public static final AssetBuilderCodec<String, A7EntityAsset> CODEC = AssetBuilderCodec.builder(
            A7EntityAsset.class, A7EntityAsset::new, Codec.STRING,
            (a, id) -> a.id = id, a -> a.id, (a, data) -> a.data = data, a -> a.data)
        .<String[]>appendInherited(new KeyedCodec<>("Labels", Codec.STRING_ARRAY), (a, v) -> a.labels = v, a -> a.labels, (a, p) -> a.labels = p.labels).add()
        .<String[]>appendInherited(new KeyedCodec<>("Labels+", AppendList.CODEC), (a, v) -> a.labelsAdd = v, a -> a.labelsAdd, (a, p) -> a.labelsAdd = p.labelsAdd).add()
        .<A7Translation>appendInherited(new KeyedCodec<>("TranslationProperties", A7Translation.CODEC), (a, v) -> a.translation = v, a -> a.translation, (a, p) -> a.translation = p.translation)
        .documentation("Name and Description translation keys, as on an item.").add()
        .<String>appendInherited(new KeyedCodec<>("Icon", Codec.STRING), (a, v) -> a.icon = v, a -> a.icon, (a, p) -> a.icon = p.icon).add()
        .<Formula>appendInherited(new KeyedCodec<>("Lifetime", Formula.CODEC), (a, v) -> a.lifetime = v, a -> a.lifetime, (a, p) -> a.lifetime = p.lifetime)
        .documentation("Seconds until it ends with Expired. 0 or absent = until something ends it.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Params", MergeDoc.CODEC), (a, v) -> a.params = v, a -> a.params, (a, p) -> a.params = p.params).add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Vars", MergeDoc.CODEC), (a, v) -> a.vars = v, a -> a.vars, (a, p) -> a.vars = p.vars).add()
        .<BsonValue>appendInherited(new KeyedCodec<>("Model", RawBsonArrayCodec.INSTANCE), (a, v) -> a.model = v, a -> a.model, (a, p) -> a.model = p.model)
        .documentation("A model body: \"Fireball\" or { \"Asset\": \"Fireball\", \"Scale\": formula }.").add()
        .<BsonValue>appendInherited(new KeyedCodec<>("Npc", RawBsonArrayCodec.INSTANCE), (a, v) -> a.npc = v, a -> a.npc, (a, p) -> a.npc = p.npc)
        .documentation("An NPC body: \"Role\" or { \"Role\": \"...\" }.").add()
        .<BsonValue>appendInherited(new KeyedCodec<>("Projectile", RawBsonArrayCodec.INSTANCE), (a, v) -> a.projectile = v, a -> a.projectile, (a, p) -> a.projectile = p.projectile)
        .documentation("An engine projectile body: \"Config\" or { \"Config\": \"...\" }.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Area", MergeDoc.CODEC), (a, v) -> a.area = v, a -> a.area, (a, p) -> a.area = p.area)
        .documentation("{ Radius, Filter, OnEnter, OnLeave }: who is inside, entered and left.").add()
        .<BsonValue>appendInherited(new KeyedCodec<>("Motion", RawBsonArrayCodec.INSTANCE), (a, v) -> a.motion = v, a -> a.motion, (a, p) -> a.motion = p.motion)
        .documentation("Motion in every state unless a state sets its own: \"Still\" or { \"Follow\" | \"Travel\" | \"Drift\": { ... } }.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Every", MergeDoc.CODEC), (a, v) -> a.every = v, a -> a.every, (a, p) -> a.every = p.every)
        .documentation("Interval (formula) -> hook, in every state unless a state removes it with null.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("On", MergeDoc.CODEC), (a, v) -> a.on = v, a -> a.on, (a, p) -> a.on = p.on)
        .documentation("Event -> hook, in every state unless a state overrides or removes it.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Components", MergeDoc.CODEC), (a, v) -> a.components = v, a -> a.components, (a, p) -> a.components = p.components)
        .documentation("Extension behaviours a host mod registered (Clash, Taming, ...), attached at spawn.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Structure", MergeDoc.CODEC), (a, v) -> a.structure = v, a -> a.structure, (a, p) -> a.structure = p.structure)
        .documentation("Blocks it builds when it spawns and gives back when it ends: the framework's structure schema (Figures, Decorations, BuildSeconds, ClearSeconds, Sweep, Restore, ...) with ability7 formulas.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Names", MergeDoc.CODEC), (a, v) -> a.names = v, a -> a.names, (a, p) -> a.names = p.names)
        .documentation("Text params: \"@Name\" anywhere in Structure is replaced by its value before it compiles (a block, a generator's block role).").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Pool", MergeDoc.CODEC), (a, v) -> a.pool = v, a -> a.pool, (a, p) -> a.pool = p.pool)
        .documentation("{ Max, Rate, StartPaused }: an energy pool that drains (or fills) per second; empty ends it with Depleted.").add()
        .append(new KeyedCodec<>("Abstract", Codec.BOOLEAN), (a, v) -> a.isAbstract = v, a -> a.isAbstract)
        .documentation("A parent only: never compiled or spawned. Not inherited.").add()
        .<Boolean>appendInherited(new KeyedCodec<>("Persist", Codec.BOOLEAN), (a, v) -> a.persist = v, a -> a.persist, (a, p) -> a.persist = p.persist)
        .documentation("Saved with its chunk and resumed after a restart (bodiless entities: params, vars, state, life, pool and structure come back; timers and the area start over).").add()
        .<String>appendInherited(new KeyedCodec<>("OwnerAway", Codec.STRING), (a, v) -> a.ownerAway = v, a -> a.ownerAway, (a, p) -> a.ownerAway = p.ownerAway)
        .documentation("When its owner leaves without dying (logs out, is unloaded): End (default, OwnerLost), Wait (frozen until the owner is back, by UUID), or Host (the host mod decides per owner).").add()
        .<Double>appendInherited(new KeyedCodec<>("OwnerAwaySeconds", Codec.DOUBLE), (a, v) -> a.ownerAwaySeconds = v, a -> a.ownerAwaySeconds, (a, p) -> a.ownerAwaySeconds = p.ownerAwaySeconds)
        .documentation("How long a waiting entity waits for its owner, in ticking world time, before it ends OwnerLost (default 60).").add()
        .<String>appendInherited(new KeyedCodec<>("DefaultState", Codec.STRING), (a, v) -> a.defaultState = v, a -> a.defaultState, (a, p) -> a.defaultState = p.defaultState)
        .documentation("The state it spawns in. Defaults to the first state.").add()
        .<String>appendInherited(new KeyedCodec<>("OwnerDeath", Codec.STRING), (a, v) -> a.ownerDeath = v, a -> a.ownerDeath, (a, p) -> a.ownerDeath = p.ownerDeath)
        .documentation("End (with OwnerLost) when its owner dies, or Keep (the default) and outlive them.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("States", MergeDoc.CODEC), (a, v) -> a.states = v, a -> a.states, (a, p) -> a.states = p.states)
        .documentation("Name -> { OnEnter, OnExit, Motion, Every, On }.").add()
        .<BsonValue>appendInherited(new KeyedCodec<>("OnSpawn", RawBsonArrayCodec.INSTANCE), (a, v) -> a.onSpawn = v, a -> a.onSpawn, (a, p) -> a.onSpawn = p.onSpawn).add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("OnEnd", MergeDoc.CODEC), (a, v) -> a.onEnd = v, a -> a.onEnd, (a, p) -> a.onEnd = p.onEnd).add()
        .build();

    private static AssetStore<String, A7EntityAsset, IndexedLookupTableAssetMap<String, A7EntityAsset>> ASSET_STORE;

    protected String id;
    protected AssetExtraInfo.Data data;
    protected String[] labels = new String[0];
    protected String[] labelsAdd = new String[0];
    @Nullable
    protected A7Translation translation;
    @Nullable
    protected String icon;
    @Nullable
    protected Formula lifetime;
    @Nullable
    protected String defaultState;
    protected String ownerDeath;
    @Nullable
    protected BsonValue model, npc, projectile, motion, onSpawn;
    @Nullable
    protected BsonDocument params, vars, area, every, on, components, states, onEnd, structure, names, pool;
    @Nullable
    protected Boolean isAbstract;
    @Nullable
    protected Boolean persist;
    @Nullable
    protected String ownerAway;
    @Nullable
    protected Double ownerAwaySeconds;
    protected boolean unknown;

    public A7EntityAsset() {}

    public A7EntityAsset(String id) {
        this.id = id;
    }

    public static AssetStore<String, A7EntityAsset, IndexedLookupTableAssetMap<String, A7EntityAsset>> getAssetStore()
    {
        if (ASSET_STORE == null) ASSET_STORE = AssetRegistry.getAssetStore(A7EntityAsset.class);
        return ASSET_STORE;
    }

    public static IndexedLookupTableAssetMap<String, A7EntityAsset> getAssetMap() {
        return getAssetStore().getAssetMap();
    }

    public static A7EntityAsset getUnknownFor(String id)
    {
        A7EntityAsset a = new A7EntityAsset(id);
        a.unknown = true;
        return a;
    }

    @Override
    public String getId() {
        return id;
    }

    public boolean isUnknown() {
        return unknown;
    }

    public String[] labels() {
        return AppendList.join(labels, labelsAdd);
    }

    public String nameKey() {
        return A7Translation.nameKey(translation, "entities", id);
    }

    public String descriptionKey() {
        return A7Translation.descriptionKey(translation, "entities", id);
    }

    @Nullable
    public String icon() {
        return icon;
    }

    @Nullable
    public Formula lifetime() {
        return lifetime;
    }

    @Nullable
    public boolean endOnOwnerDeath() {
        return "End".equals(ownerDeath);
    }

    public String defaultState() {
        return defaultState;
    }

    @Nullable
    public BsonValue model() {
        return model;
    }

    @Nullable
    public BsonValue npc() {
        return npc;
    }

    @Nullable
    public BsonValue projectile() {
        return projectile;
    }

    @Nullable
    public BsonValue motion() {
        return motion;
    }

    @Nullable
    public BsonValue onSpawn() {
        return onSpawn;
    }

    @Nullable
    public BsonDocument area() {
        return area;
    }

    public BsonDocument params() {
        return params != null ? params : new BsonDocument();
    }

    public BsonDocument vars() {
        return vars != null ? vars : new BsonDocument();
    }

    public BsonDocument every() {
        return every != null ? every : new BsonDocument();
    }

    public BsonDocument on() {
        return on != null ? on : new BsonDocument();
    }

    public BsonDocument components() {
        return components != null ? components : new BsonDocument();
    }

    public BsonDocument states() {
        return states != null ? states : new BsonDocument();
    }

    public BsonDocument onEnd() {
        return onEnd != null ? onEnd : new BsonDocument();
    }

    @Nullable
    public BsonDocument structure() {
        return structure;
    }

    public BsonDocument names() {
        return names != null ? names : new BsonDocument();
    }

    @Nullable
    public BsonDocument pool() {
        return pool;
    }

    public boolean isAbstract() {
        return isAbstract != null && isAbstract;
    }

    public boolean persist() {
        return persist != null && persist;
    }

    @Nullable
    public String ownerAway() {
        return ownerAway;
    }

    public float ownerAwaySeconds() {
        return ownerAwaySeconds != null ? ownerAwaySeconds.floatValue() : 60f;
    }
}
