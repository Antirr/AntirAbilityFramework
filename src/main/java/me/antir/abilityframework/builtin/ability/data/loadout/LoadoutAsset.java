package me.antir.abilityframework.builtin.ability.data.loadout;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.codec.AssetCodecMapCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import me.antir.abilityframework.builtin.ability.AbilityModule;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * One owner's bars, as data. {@code Server/Ability/Loadouts/<Id>.json}.
 *
 * <pre>
 * {
 *   "Id": "Arcane",
 *   "Bars": [
 *     { "Name": "Control",   "Capacity": 4, "Accepts": ["arcane.class.control"], "Cyclable": false },
 *     { "Name": "Technique", "Capacity": 6, "Accepts": ["arcane.class.extension", "arcane.output.lapse"] },
 *     { "Name": "Combo",     "Capacity": 6, "Accepts": ["arcane.type.card"], "AllowDuplicates": true }
 *   ],
 *   "Active": "Technique"
 * }
 * </pre>
 *
 * <p>Layouts from several plugins install additively, bars reconciled by name; array order is cycle
 * order. The asset is the resting layout; per-session changes (a domain kit, stat-driven capacity)
 * stay in Java.
 */
public class LoadoutAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, LoadoutAsset>>
{
    private static final BarDef[] NO_BARS = new BarDef[0];
    private static final String[] NO_ACCEPTS = new String[0];

    /** The one non-default {@code Selection} spelling; anything else reads as Hold. */
    private static final String TRANSIENT = "Transient";

    /** One authored bar definition; every install mints fresh {@link LoadoutBar}s from it. */
    public static class BarDef
    {
        public static final BuilderCodec<BarDef> CODEC = BuilderCodec.builder(BarDef.class, BarDef::new)
            .append(new KeyedCodec<>("Name", Codec.STRING, true), (b, v) -> b.name = v, b -> b.name)
            .documentation("The bar's name. Contents persist under it, and an install reconciles by it.").add()
            .<Integer>append(new KeyedCodec<>("Capacity", Codec.INTEGER),
                (b, v) -> b.capacity = v != null ? Math.max(1, v) : 5, b -> b.capacity)
            .documentation("How many slots; default 5.").add()
            .append(new KeyedCodec<>("Accepts", Codec.STRING_ARRAY),
                (b, v) -> b.accepts = v != null ? v : NO_ACCEPTS, b -> b.accepts.length == 0 ? null : b.accepts)
            .documentation("Dotted ability tags this bar takes, in the same flat-list shape an ability's own Tags block uses "
                + "(e.g. [\"arcane.output.lapse\", \"arcane.class.domain\"]). ANY one matching accepts, and a path matches "
                + "every ability declaring it or anything beneath it, so \"arcane.output\" takes lapse, reversal and maximum "
                + "alike. Omit for an open bar.").add()
            .<Boolean>append(new KeyedCodec<>("Cyclable", Codec.BOOLEAN),
                (b, v) -> b.cyclable = v == null || v, b -> b.cyclable ? null : Boolean.FALSE)
            .documentation("Whether a loadout cycle may land here; default true.").add()
            .<Boolean>append(new KeyedCodec<>("AllowDuplicates", Codec.BOOLEAN),
                (b, v) -> b.allowDuplicates = v != null && v, b -> b.allowDuplicates ? Boolean.TRUE : null)
            .documentation("Whether the same ability may sit in two slots of this bar; default false.").add()
            .append(new KeyedCodec<>("Selection", Codec.STRING),
                (b, v) -> b.holdSelection = !TRANSIENT.equalsIgnoreCase(v),
                b -> b.holdSelection ? null : TRANSIENT)
            .documentation("How this bar's cursor behaves. \"Hold\" (default) selects slot 0 up front, moves on a slot "
                + "press and stays there. \"Transient\" selects nothing up front — the slotless buttons are dead until "
                + "a slot key is pressed — and releases the selection again when the cast it armed ends, unless the "
                + "ability binds a move on some other button.").add()
            .build();

        private String name = "";
        private int capacity = 5;
        private String[] accepts = NO_ACCEPTS;
        private boolean cyclable = true;
        private boolean allowDuplicates;
        private boolean holdSelection = true;

        public String name() {
            return this.name;
        }

        public LoadoutBar mint()
        {
            return new LoadoutBar(this.name, this.capacity, this.accepts)
                .cyclable(this.cyclable)
                .allowDuplicates(this.allowDuplicates)
                .holdSelection(this.holdSelection);
        }
    }

    public static final BuilderCodec<LoadoutAsset> CODEC = BuilderCodec.builder(LoadoutAsset.class, LoadoutAsset::new)
        .append(new KeyedCodec<>("Bars", new ArrayCodec<>(BarDef.CODEC, BarDef[]::new), true),
            (a, v) -> a.bars = v != null ? v : NO_BARS, a -> a.bars)
        .documentation("The bars this owner installs, in cycle order.").add()
        .append(new KeyedCodec<>("Active", Codec.STRING),
            (a, v) -> a.active = v, a -> a.active)
        .documentation("Bar to focus when this layout installs onto an entity with no selection yet.").add()
        .build();

    /** Store codec: dispatches on "Type" (defaulting to Loadout) and owns the id/data wiring. */
    public static final AssetCodecMapCodec<String, LoadoutAsset> MAP_CODEC = new AssetCodecMapCodec<>(
        Codec.STRING,
        (a, v) -> a.id = v, a -> a.id,
        (a, v) -> a.data = v, a -> a.data,
        true);

    static
    {
        MAP_CODEC.register("Loadout", LoadoutAsset.class, CODEC);
    }

    private String id = "";
    private AssetExtraInfo.Data data;
    private BarDef[] bars = NO_BARS;
    @Nullable
    private String active;

    @Nullable
    public static IndexedLookupTableAssetMap<String, LoadoutAsset> getAssetMap()
    {
        AbilityModule module = AbilityModule.get();
        return module != null ? module.getLoadoutAssetMap() : null;
    }

    /** Every loaded layout, sorted by id so install (and so cycle) order is stable across restarts. */
    public static List<LoadoutAsset> all()
    {
        IndexedLookupTableAssetMap<String, LoadoutAsset> map = getAssetMap();
        if (map == null) return List.of();

        List<LoadoutAsset> found = new ArrayList<>(map.getAssetMap().values());
        found.removeIf(layout -> layout == null || layout.bars.length == 0);
        found.sort((a, b) -> a.getId().compareToIgnoreCase(b.getId()));
        return found;
    }

    /** Whether any layout is authored; decides if an entity needs a loadout component. */
    public static boolean anyAuthored() {
        return !all().isEmpty();
    }

    @Override
    public String getId() {
        return this.id;
    }

    public void setId(String id) {
        this.id = id != null ? id : "";
    }

    public AssetExtraInfo.Data getData() {
        return this.data;
    }

    public void setData(AssetExtraInfo.Data data) {
        this.data = data;
    }

    public BarDef[] bars() {
        return this.bars;
    }

    @Nullable
    public String active() {
        return this.active;
    }

    public LoadoutBar[] mint()
    {
        if (this.bars.length == 0) return LoadoutBar.EMPTY_ARRAY;

        LoadoutBar[] minted = new LoadoutBar[this.bars.length];
        for (int i = 0; i < this.bars.length; i++)
            minted[i] = this.bars[i].mint();

        return minted;
    }

    /** Inert replacement installed when a layout file is removed (indexed slots persist). */
    public static LoadoutAsset getUnknownFor(String id)
    {
        LoadoutAsset asset = new LoadoutAsset();
        asset.id = id != null ? id : "";
        return asset;
    }

    @Override
    public String toString() {
        return "LoadoutAsset{" + this.id + ", " + this.bars.length + " bars}";
    }
}
