package me.antir.abilityframework.builtin.ability.data.item;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.function.FunctionCodec;
import com.hypixel.hytale.server.core.Message;

import me.antir.abilityframework.builtin.itemExtension.data.IItemExtension;
import me.antir.abilityframework.builtin.itemExtension.data.ItemDescriptionBuilder;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Set;

/**
 * An item that declares an ability of its own and hands it over while held or worn.
 *
 * <pre>"AAF_Ability": {
 *     "Where": "Held",
 *     "Parent": "Cursed_Base",
 *     "Tags": ["Melee"],
 *     "Execute": [ { "PlayAnimation": "Slash" }, { "DealDamage": { "Amount": 12 } } ]
 * }</pre>
 *
 * <ul>
 * <li>Keyed {@code "AAF_Ability"}, not {@code "Ability"}: extension keys share the engine
 *     {@code Item}'s root namespace, which already owns {@code Ability}.</li>
 * <li>The body is an ordinary ability document (same keys and compiler); {@code Parent} may name a
 *     file, another item's declaration, or a Java-built ability.</li>
 * <li>{@link #WHERE}, {@link #LEVEL} and {@link #ID} belong to the grant and are stripped before
 *     compile. Without {@code Id} the ability is {@code item:<itemId>}; a file with the same id wins.</li>
 * <li>Declared per item type at load ({@link ItemAbilities}); a body on a stack override is refused.</li>
 * </ul>
 */
public final class ItemAbilityExtension implements IItemExtension
{
    public static final String WHERE = "Where";

    public static final String LEVEL = "Level";

    /** The id to declare it under, instead of one derived from the item. */
    public static final String ID = "Id";

    private static final Set<String> RESERVED = Set.of(WHERE, LEVEL, ID);

    /** Wraps the raw document, as {@code AbilityAsset} does. */
    public static final Codec<ItemAbilityExtension> CODEC =
        new FunctionCodec<>(Codec.BSON_DOCUMENT, ItemAbilityExtension::of, ItemAbilityExtension::body);

    public static final KeyedCodec<ItemAbilityExtension> KEYED_CODEC = new KeyedCodec<>("AAF_Ability", CODEC);

    private BsonDocument body = new BsonDocument();

    public ItemAbilityExtension() {}

    public static ItemAbilityExtension of(@Nullable BsonDocument body)
    {
        ItemAbilityExtension extension = new ItemAbilityExtension();
        extension.body = body != null ? body : new BsonDocument();
        return extension;
    }

    /** As authored, reserved keys included. */
    public BsonDocument body() {
        return this.body;
    }

    public boolean isEmpty() {
        return this.body.isEmpty();
    }

    public Placement where() {
        return Placement.of(Bson.get(this.body, WHERE));
    }

    public int level() {
        return Math.max(1, Bson.i(this.body, LEVEL, 1));
    }

    /** The authored id, or empty to derive one from the item. */
    public String authoredId()
    {
        String id = Bson.str(this.body, ID, "");
        return id != null ? id : "";
    }

    public String idFor(String itemId) {
        return !authoredId().isEmpty() ? authoredId() : "item:" + itemId;
    }

    public boolean appliesIn(String placeId, ItemPlaces.Kind kind) {
        return where().accepts(placeId, kind);
    }

    /** A stripped copy of the body; the authored one must keep its grant keys. */
    public BsonDocument abilityDocument()
    {
        BsonDocument stripped = this.body.clone();
        for (String key : RESERVED) stripped.remove(key);
        return stripped;
    }

    @Override
    public void describe(@Nonnull ItemDescriptionBuilder out)
    {
        if (isEmpty()) return;

        String declared = Bson.str(this.body, "DisplayName", "");
        String name = declared != null && !declared.isEmpty() ? declared : "Ability";
        out.add(ItemDescriptionBuilder.SECTION_ABILITIES,
            Message.raw(name + " (" + where().describe() + ")").color("#7FD4FF"));
    }
}
