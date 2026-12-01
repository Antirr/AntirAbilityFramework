package me.antir.abilityframework.builtin.ability.data.asset;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import me.antir.abilityframework.data.asset.AbilityAssetCodec;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * One input policy file: what a button does before it becomes a cast. Keyed by button, not by the
 * items binding it, so one rule governs every binding.
 *
 * <p>Loads before abilities: the compiler declares the keys a move's button policy will seed.
 *
 * @see me.antir.abilityframework.builtin.ability.data.cast.InputPolicy for the authored shape
 */
public class InputPolicyAsset extends RawDocumentAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, InputPolicyAsset>>
{
    public static final AbilityAssetCodec<InputPolicyAsset> MAP_CODEC = new AbilityAssetCodec<>(InputPolicyAsset::new);

    public static IndexedLookupTableAssetMap<String, InputPolicyAsset> getAssetMap() {
        return AbilityModule.get().getInputPolicyAssetMap();
    }

    /** {@code "Input"}: the button this governs; defaults to the file name. */
    public String input() {
        return Bson.str(this.body, "Input", this.id);
    }

    /** The condition that refuses a press, asked at the press and again at the verdict; null for none. */
    @Nullable
    public BsonValue refuse() {
        return Bson.get(this.body, "Refuse");
    }

    /** The condition that means "standing still", which picks between the two settles; null for none. */
    @Nullable
    public BsonValue still() {
        return Bson.get(this.body, "Still");
    }

    @Nullable
    public BsonDocument settle() {
        return Bson.doc(this.body, "Settle");
    }

    @Nullable
    public BsonDocument poll() {
        return Bson.doc(this.body, "Poll");
    }

    @Nullable
    public BsonDocument allowance() {
        return Bson.doc(this.body, "Allowance");
    }

    /** Whether the press-time look is remembered for the cast. See {@code InputPolicy.aims()}. */
    public boolean aim() {
        return Bson.bool(this.body, "Aim", false);
    }

    /** Inert replacement installed when a policy file is removed (indexed slots persist). */
    public static InputPolicyAsset getUnknownFor(String id) {
        return unknown(new InputPolicyAsset(), id);
    }
}
