package me.antir.abilityframework.builtin.ability7.asset;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.codec.AssetBuilderCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import org.bson.BsonDocument;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * An ability: params, vars and moves. Everything meant to be partly overridden ({@code Params},
 * {@code Vars}, {@code Moves} and everything inside a move) is a keyed map merged with the
 * {@code Parent}'s key by key ({@link MergeDoc}) and decoded into typed specs at link time.
 *
 * <pre>
 * { "Parent": "Base_Technique", "Labels": ["Technique", "Blue"], "MaxLevel": 10,
 *   "TranslationProperties": { "Name": "server.ability7.abilities.Pull_Orb.name" }, "Icon": "Icons/...png",
 *   "Params": { "Damage": [8, 10, 12], "Radius": "3 + 0.2 * Level" },
 *   "Moves": { "Cast": { "Input": "Ability1", "Charge": { ... }, "OnActivate": { ... } } } }
 * </pre>
 *
 * {@code Labels} rather than {@code Tags}: the engine owns {@code Tags} on every asset.
 */
public class A7AbilityAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, A7AbilityAsset>>
{
    public static final String PATH = "Ability7/Abilities";

    @Nonnull
    public static final AssetBuilderCodec<String, A7AbilityAsset> CODEC = AssetBuilderCodec.builder(
            A7AbilityAsset.class, A7AbilityAsset::new, Codec.STRING,
            (a, id) -> a.id = id, a -> a.id, (a, data) -> a.data = data, a -> a.data)
        .<String[]>appendInherited(new KeyedCodec<>("Labels", Codec.STRING_ARRAY), (a, v) -> a.labels = v, a -> a.labels, (a, p) -> a.labels = p.labels)
        .documentation("Hierarchical labels modifiers target ('Technique', 'Technique.Blue').").add()
        .<String[]>appendInherited(new KeyedCodec<>("Labels+", AppendList.CODEC), (a, v) -> a.labelsAdd = v, a -> a.labelsAdd, (a, p) -> a.labelsAdd = p.labelsAdd)
        .documentation("Labels added to the parent's instead of replacing them.").add()
        .<Integer>appendInherited(new KeyedCodec<>("MaxLevel", Codec.INTEGER), (a, v) -> a.maxLevel = v, a -> a.maxLevel, (a, p) -> a.maxLevel = p.maxLevel).add()
        .<String>appendInherited(new KeyedCodec<>("Group", Codec.STRING), (a, v) -> a.group = v, a -> a.group, (a, p) -> a.group = p.group)
        .documentation("Cooldown group shared with other abilities. Defaults to the ability's own id.").add()
        .<A7Translation>appendInherited(new KeyedCodec<>("TranslationProperties", A7Translation.CODEC), (a, v) -> a.translation = v, a -> a.translation, (a, p) -> a.translation = p.translation)
        .documentation("Name and Description translation keys, as on an item.").add()
        .<String>appendInherited(new KeyedCodec<>("Icon", Codec.STRING), (a, v) -> a.icon = v, a -> a.icon, (a, p) -> a.icon = p.icon).add()
        .<Boolean>appendInherited(new KeyedCodec<>("CancelOnOtherClick", Codec.BOOLEAN), (a, v) -> a.cancelOnOtherClick = v, a -> a.cancelOnOtherClick, (a, p) -> a.cancelOnOtherClick = p.cancelOnOtherClick)
        .documentation("Default for every move: pressing another key cancels the running cast. Unset = the config's default.").add()
        .<Boolean>appendInherited(new KeyedCodec<>("FailOnDamage", Codec.BOOLEAN), (a, v) -> a.failOnDamage = v, a -> a.failOnDamage, (a, p) -> a.failOnDamage = p.failOnDamage)
        .documentation("Default for every move: taking damage ends the running cast.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Params", MergeDoc.CODEC), (a, v) -> a.params = v, a -> a.params, (a, p) -> a.params = p.params)
        .documentation("Name -> number, formula or per-level table. Everything else reads them by name.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Vars", MergeDoc.CODEC), (a, v) -> a.vars = v, a -> a.vars, (a, p) -> a.vars = p.vars)
        .documentation("Name -> initial value or { Initial, Min, Max, Decay, DecayDelay }. Mutable numbers that live on the ability instance.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Formulas", MergeDoc.CODEC), (a, v) -> a.formulas = v, a -> a.formulas, (a, p) -> a.formulas = p.formulas)
        .documentation("Name -> formula read live where it is used (Status, Stat, vars...). Params bake per level; formulas do not.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Modes", MergeDoc.CODEC), (a, v) -> a.modes = v, a -> a.modes, (a, p) -> a.modes = p.modes)
        .documentation("Name -> mode. Exactly one mode is chosen; a move with Active.Modes runs the chosen mode's Tasks and its lit Toggles' Tasks.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Moves", MergeDoc.CODEC), (a, v) -> a.moves = v, a -> a.moves, (a, p) -> a.moves = p.moves)
        .documentation("Name -> move. Each move has its own input, charge, costs and hooks.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Progression", MergeDoc.CODEC), (a, v) -> a.progression = v, a -> a.progression, (a, p) -> a.progression = p.progression)
        .documentation("{ XpToNext, Experience: { Activate, Dealt, Killed, Damaged, Witnessed }, OnLevelUp, OnLearned, Notify }.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Focus", MergeDoc.CODEC), (a, v) -> a.focus = v, a -> a.focus, (a, p) -> a.focus = p.focus)
        .documentation("{ OnLeave }: FocusKeys. OnLeave runs when the focus leaves this ability (another slot key, a put-down, a bar change): what it was holding for the mouse keys is let go.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Unlock", MergeDoc.CODEC), (a, v) -> a.unlock = v, a -> a.unlock, (a, p) -> a.unlock = p.unlock)
        .documentation("{ Requires: [...], Trigger, Chance, Level, Equip, Message }: how play teaches it.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Specials", MergeDoc.CODEC), (a, v) -> a.specials = v, a -> a.specials, (a, p) -> a.specials = p.specials)
        .documentation("{ Size, Open, Within, MinKeys, Move, Default: [ { Keys, Card } ] }: press patterns across this ability's moves (each move's Token), each playing a card.").add()
        .<Boolean>appendInherited(new KeyedCodec<>("DecksPerMode", Codec.BOOLEAN), (a, v) -> a.decksPerMode = v, a -> a.decksPerMode, (a, p) -> a.decksPerMode = p.decksPerMode)
        .documentation("Each mode keeps its own decks and specials (a stance per mode): the chosen mode picks which the player plays.").add()
        .append(new KeyedCodec<>("Abstract", Codec.BOOLEAN), (a, v) -> a.isAbstract = v, a -> a.isAbstract)
        .documentation("A parent only: never compiled, learned or bound (a technique template). Not inherited.").add()
        .<Boolean>appendInherited(new KeyedCodec<>("Innate", Codec.BOOLEAN), (a, v) -> a.innate = v, a -> a.innate, (a, p) -> a.innate = p.innate)
        .documentation("Its keys are bound while it is learned, without a loadout slot (a combat deck beside a full loadout of techniques). Under FocusKeys it takes a slot key only while one of its moves there passes a synced When.").add()
        .build();

    private static AssetStore<String, A7AbilityAsset, IndexedLookupTableAssetMap<String, A7AbilityAsset>> ASSET_STORE;

    protected String id;
    protected AssetExtraInfo.Data data;
    protected String[] labels = new String[0];
    protected String[] labelsAdd = new String[0];
    protected int maxLevel = 10;
    @Nullable
    protected String group;
    @Nullable
    protected A7Translation translation;
    @Nullable
    protected String icon;
    @Nullable
    protected Boolean cancelOnOtherClick, failOnDamage;
    @Nullable
    protected BsonDocument params;
    @Nullable
    protected BsonDocument vars;
    @Nullable
    protected BsonDocument formulas;
    @Nullable
    protected BsonDocument modes;
    @Nullable
    protected BsonDocument moves;
    @Nullable
    protected BsonDocument progression;
    @Nullable
    protected BsonDocument unlock;
    @Nullable
    protected BsonDocument focus;
    @Nullable
    protected BsonDocument specials;
    @Nullable
    protected Boolean decksPerMode;
    @Nullable
    protected Boolean innate;
    @Nullable
    protected Boolean isAbstract;
    protected boolean unknown;

    public A7AbilityAsset() {}

    public A7AbilityAsset(String id) {
        this.id = id;
    }

    public static AssetStore<String, A7AbilityAsset, IndexedLookupTableAssetMap<String, A7AbilityAsset>> getAssetStore()
    {
        if (ASSET_STORE == null) ASSET_STORE = AssetRegistry.getAssetStore(A7AbilityAsset.class);
        return ASSET_STORE;
    }

    public static IndexedLookupTableAssetMap<String, A7AbilityAsset> getAssetMap() {
        return getAssetStore().getAssetMap();
    }

    /** Inert slot left behind when a file is removed; indexed tables cannot compact. */
    public static A7AbilityAsset getUnknownFor(String id)
    {
        A7AbilityAsset a = new A7AbilityAsset(id);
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

    public int maxLevel() {
        return Math.max(1, maxLevel);
    }

    public String group() {
        return group != null && !group.isEmpty() ? group : id;
    }

    public String nameKey() {
        return A7Translation.nameKey(translation, "abilities", id);
    }

    public String descriptionKey() {
        return A7Translation.descriptionKey(translation, "abilities", id);
    }

    @Nullable
    public String icon() {
        return icon;
    }

    @Nullable
    public Boolean cancelOnOtherClick() {
        return cancelOnOtherClick;
    }

    @Nullable
    public Boolean failOnDamage() {
        return failOnDamage;
    }

    public BsonDocument params() {
        return params != null ? params : new BsonDocument();
    }

    public BsonDocument vars() {
        return vars != null ? vars : new BsonDocument();
    }

    public BsonDocument moves() {
        return moves != null ? moves : new BsonDocument();
    }

    public BsonDocument formulas() {
        return formulas != null ? formulas : new BsonDocument();
    }

    public BsonDocument modes() {
        return modes != null ? modes : new BsonDocument();
    }

    @Nullable
    public BsonDocument progression() {
        return progression;
    }

    @Nullable
    public BsonDocument unlock() {
        return unlock;
    }

    @Nullable
    public BsonDocument focus() {
        return focus;
    }

    @Nullable
    public BsonDocument specials() {
        return specials;
    }

    public boolean isAbstract() {
        return isAbstract != null && isAbstract;
    }

    public boolean innate() {
        return innate != null && innate;
    }

    public boolean decksPerMode() {
        return decksPerMode != null && decksPerMode;
    }
}
