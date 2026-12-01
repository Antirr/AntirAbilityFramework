package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.codec.AssetCodecMapCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Area;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.BlockStructure;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Reservoir;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One JSON file per construct (design doc 8): {@code constructs/*.json}, {@code "Type":
 * "Construct"}. The single definition for anything spawned with independent lifetime — a
 * summon, an area, a domain piece, or a projectile (a construct whose {@code Behaviors}
 * include {@code Projectile}). Holds the model, lifetime, lifecycle action lists
 * (OnSpawn/OnTick/OnHitEntity/OnHitBlock/OnExpire/OnHitBy) and the behavior/Area/Reservoir/
 * BlockStructure makeup. {@code SpawnConstruct} just names one; per-cast spawn parameters
 * (count, placement, aim, stagger) stay on that action. Hot-reload + {@code Parent}
 * inheritance via the engine asset store; {@link ConstructDefinitions} links + flattens it.
 */
public class ConstructAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, ConstructAsset>>
{
    /** One entry in a weighted model pool: {"Model": "Piranha", "Scale": 1.5, "Weight": 5}. */
    public static class ModelVariant
    {
        public static final BuilderCodec<ModelVariant> CODEC = BuilderCodec.builder(ModelVariant.class, ModelVariant::new)
                .append(new KeyedCodec<>("Model", Codec.STRING, true), (m, v) -> m.model = v, m -> m.model)
                .documentation("Model asset id rendered for this variant.").add()
                .<Float>append(new KeyedCodec<>("Scale", Codec.FLOAT), (m, v) -> m.scale = v != null ? v : 1.0f, m -> m.scale)
                .documentation("Per-variant scale multiplier (times the construct's base Scale).").add()
                .<Float>append(new KeyedCodec<>("Weight", Codec.FLOAT), (m, v) -> m.weight = v != null ? v : 1.0f, m -> m.weight)
                .documentation("Relative selection weight; higher = rolled more often.").add()
                .build();

        public String model;
        public float scale = 1.0f;
        public float weight = 1.0f;
    }

    /** OnTick block: {"IntervalSeconds": 0.25, "Actions": [...]}. */
    public static class TickDef
    {
        public static final BuilderCodec<TickDef> CODEC = BuilderCodec.builder(TickDef.class, TickDef::new)
            .append(new KeyedCodec<>("IntervalSeconds", ScaledFloat.CODEC), (t, v) -> t.intervalSeconds = v, t -> t.intervalSeconds).add()
            .append(new KeyedCodec<>("Actions", ActionList.CODEC), (t, v) -> t.actions = v, t -> t.actions).add()
            .build();

        public ScaledFloat intervalSeconds = ScaledFloat.of(0.25f);
        public ActionList actions = ActionList.EMPTY;
    }

    public static final BuilderCodec<ConstructAsset> CODEC;

    public static final AssetCodecMapCodec<String, ConstructAsset> MAP_CODEC = new AssetCodecMapCodec<>(Codec.STRING,
        (a, v) -> a.id = v, a -> a.id, (a, v) -> a.data = v, a -> a.data, true);

    private String id;
    private AssetExtraInfo.Data data;
    private boolean abstractTemplate;

    int maxLevel = 1;
    String model;
    String[] models = new String[0];
    ModelVariant[] modelVariants = new ModelVariant[0];
    float scale = 1.0f;
    float scaleVariance = 0.0f;
    float hitBox = 0.0f;
    ScaledFloat lifetimeSeconds = ScaledFloat.of(30.0f);
    boolean suspendable;
    ActionList onSpawn = ActionList.EMPTY;
    TickDef onTick;
    ActionList onHitEntity = ActionList.EMPTY;
    ActionList onHitBlock = ActionList.EMPTY;
    ActionList onExpire = ActionList.EMPTY;
    ActionList onHitBy = ActionList.EMPTY;
    ConstructBehavior[] behaviors = new ConstructBehavior[0];
    Area area;
    BlockStructure blockStructure;
    Reservoir reservoir;
    Map<String, Double> initialData = Map.of();

    @Override
    public String getId() {
        return id;
    }

    /** Template-only asset (see "Abstract"): a Parent for other constructs, never spawned directly. */
    public boolean isAbstract() {
        return abstractTemplate;
    }

    /** Inert replacement installed when a construct file is removed (indexed slots persist). */
    public static ConstructAsset getUnknownFor(String id)
    {
        ConstructAsset asset = new ConstructAsset();
        asset.id = id;
        asset.lifetimeSeconds = ScaledFloat.of(0.0f);
        return asset;
    }

    public static IndexedLookupTableAssetMap<String, ConstructAsset> getAssetMap() {
        return AbilitiesModule.getConstructAssetMap();
    }

    /**
     * The "Parent" copy step: every authorable field is taken from a DEEP CLONE of the parent
     * (codec round-trip), so the child never aliases the parent's decoded objects (compiled
     * programs alias decoded ActionLists). Id/data/Abstract stay the child's own.
     */
    private void inheritFrom(ConstructAsset parent)
    {
        ConstructAsset copy = parent.cloneViaCodec();
        maxLevel = copy.maxLevel;
        model = copy.model;
        models = copy.models;
        modelVariants = copy.modelVariants;
        scale = copy.scale;
        scaleVariance = copy.scaleVariance;
        hitBox = copy.hitBox;
        lifetimeSeconds = copy.lifetimeSeconds;
        suspendable = copy.suspendable;
        onSpawn = copy.onSpawn;
        onTick = copy.onTick;
        onHitEntity = copy.onHitEntity;
        onHitBlock = copy.onHitBlock;
        onExpire = copy.onExpire;
        onHitBy = copy.onHitBy;
        behaviors = copy.behaviors;
        area = copy.area;
        blockStructure = copy.blockStructure;
        reservoir = copy.reservoir;
        initialData = copy.initialData;
    }

    /** Deep copy via codec round-trip (Parent inheritance / future variants compile against a clone). */
    public ConstructAsset cloneViaCodec()
    {
        ExtraInfo extra = ExtraInfo.THREAD_LOCAL.get();
        ConstructAsset copy = CODEC.decode(CODEC.encode(this, extra), extra);
        copy.id = id;
        copy.data = data;
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(ConstructAsset.class, ConstructAsset::new)
            // ONE appendInherited hook copies the whole asset from a deep clone of the Parent;
            // child JSON keys then overwrite whole fields (nested structures replace wholesale).
            .<Integer>appendInherited(new KeyedCodec<>("MaxLevel", Codec.INTEGER),
                (a, v) -> a.maxLevel = v, a -> a.maxLevel, (child, parent) -> child.inheritFrom(parent))
            .documentation("Levels the per-level fields bake for (a spawning ability's level is clamped into this).").add()
            .append(new KeyedCodec<>("Abstract", Codec.BOOLEAN), (a, v) -> a.abstractTemplate = v != null && v, a -> a.abstractTemplate)
            .documentation("Template-only asset: exists to be a Parent, never spawned. Not inherited.").add()
            .append(new KeyedCodec<>("Model", Codec.STRING), (a, v) -> a.model = v, a -> a.model)
            .documentation("Model asset id for the construct's visual; omit for an invisible anchor.").add()
            .append(new KeyedCodec<>("Models", Codec.STRING_ARRAY), (a, v) -> a.models = v != null ? v : new String[0], a -> a.models)
            .documentation("Random model pool: each spawn picks one (overrides Model when non-empty).").add()
            .append(new KeyedCodec<>("ModelVariants", new ArrayCodec<>(ModelVariant.CODEC, ModelVariant[]::new)),
                (a, v) -> a.modelVariants = v != null ? v : new ModelVariant[0], a -> a.modelVariants)
            .documentation("Weighted model pool with per-variant scale (overrides Model/Models).").add()
            .append(new KeyedCodec<>("Scale", Codec.FLOAT), (a, v) -> a.scale = v != null ? v : 1.0f, a -> a.scale).add()
            .append(new KeyedCodec<>("ScaleVariance", Codec.FLOAT), (a, v) -> a.scaleVariance = v != null ? v : 0.0f, a -> a.scaleVariance)
            .documentation("Per-spawn random scale jitter: scale x a random factor in [1 - variance, 1 + variance].").add()
            .<Float>append(new KeyedCodec<>("HitBox", Codec.FLOAT), (a, v) -> a.hitBox = v != null ? v : 0.0f, a -> a.hitBox)
            .documentation("Half-extent (blocks) of a collision box for a MODEL-LESS construct so rays/scans can target it (a model gives its own box). 0 = none.").add()
            .append(new KeyedCodec<>("LifetimeSeconds", ScaledFloat.CODEC), (a, v) -> a.lifetimeSeconds = v, a -> a.lifetimeSeconds)
            .documentation("The construct's lifetime; 0 = no automatic despawn. Pausable via the Timeline suspension channel. "
                + "OnExpire fires when it elapses (not on a hit-despawn).").add()
            .append(new KeyedCodec<>("Suspendable", Codec.BOOLEAN), (a, v) -> a.suspendable = v != null && v, a -> a.suspendable)
            .documentation("Routes lifetime through a pausable Sequencer (projectiles always are).").add()
            .append(new KeyedCodec<>("OnSpawn", ActionList.CODEC), (a, v) -> a.onSpawn = v, a -> a.onSpawn).add()
            .append(new KeyedCodec<>("OnTick", TickDef.CODEC), (a, v) -> a.onTick = v, a -> a.onTick)
            .documentation("Periodic actions running until the construct dies (paused by the Actions suspension channel).").add()
            .append(new KeyedCodec<>("OnHitEntity", ActionList.CODEC), (a, v) -> a.onHitEntity = v, a -> a.onHitEntity)
            .documentation("Projectile constructs: runs on the entity struck.").add()
            .append(new KeyedCodec<>("OnHitBlock", ActionList.CODEC), (a, v) -> a.onHitBlock = v, a -> a.onHitBlock)
            .documentation("Projectile constructs: runs when a solid block is struck.").add()
            .append(new KeyedCodec<>("OnExpire", ActionList.CODEC), (a, v) -> a.onExpire = v, a -> a.onExpire)
            .documentation("Runs when the construct's lifetime elapses.").add()
            .append(new KeyedCodec<>("OnHitBy", ActionList.CODEC), (a, v) -> a.onHitBy = v, a -> a.onHitBy)
            .documentation("Runs on the construct when it takes damage, attacker seeded.").add()
            .append(new KeyedCodec<>("Behaviors", new ArrayCodec<>(AbilityRegistries.BEHAVIORS, ConstructBehavior[]::new)),
                (a, v) -> a.behaviors = v != null ? v : new ConstructBehavior[0], a -> a.behaviors)
            .documentation("Construct brains (Projectile, Homing, Orbit, FreezeWhenSeen, ...).").add()
            .append(new KeyedCodec<>("Area", Area.CODEC), (a, v) -> a.area = v, a -> a.area)
            .documentation("Occupancy tracking with OnEnter/OnLeave/WhileInside hooks.").add()
            .append(new KeyedCodec<>("BlockStructure", BlockStructure.CODEC), (a, v) -> a.blockStructure = v, a -> a.blockStructure)
            .documentation("Physical blocks placed at spawn and restored when the construct ends.").add()
            .append(new KeyedCodec<>("Reservoir", Reservoir.CODEC), (a, v) -> a.reservoir = v, a -> a.reservoir)
            .documentation("Depletable value carried by the spawned construct.").add()
            .append(new KeyedCodec<>("Data", new MapCodec<>(Codec.DOUBLE, LinkedHashMap::new)), (a, v) -> a.initialData = v != null ? v : Map.of(), a -> a.initialData)
            .documentation("Initial AbilityData values on the spawned construct.").add()
            .build();
        MAP_CODEC.register("Construct", ConstructAsset.class, CODEC);
    }
}
