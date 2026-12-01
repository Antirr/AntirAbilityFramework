package me.antir.abilityframework.builtin.ability.data.item;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.schema.config.StringSchema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability.data.item.ItemPlaces.Kind;
import org.bson.BsonArray;
import org.bson.BsonString;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Where an item has to be for what it declares to count. Not an enum because hosts register their
 * own worn containers ({@link WornItems}) under arbitrary ids.
 *
 * <pre>
 * "Where": "Held"                  an active slot: hotbar, tool belt or utility bar
 * "Where": "Worn"                  any registered worn container
 * "Where": "Carried"               anywhere on the person, stowed included
 * "Where": "Any"                   held or worn (the default)
 * "Where": "Use"                   not by presence (see below)
 * "Where": "Armor"                 that engine container only
 * "Where": "arcane:equipment"     that host container only
 * "Where": [ "Held", "arcane:equipment" ]
 * </pre>
 *
 * <p>Every value but {@code Use} is swept: granted while present, lifted when put away. {@code Use}
 * grants nothing by presence; the item's own interactions teach the ability via {@code LearnAbility},
 * which outlives the item.
 */
public final class Placement
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    // ======================== KEYWORDS ========================
    public static final String HELD = "Held";
    public static final String WORN = "Worn";
    public static final String CARRIED = "Carried";
    public static final String ANY = "Any";
    public static final String USE = "Use";

    public static final Placement DEFAULT = new Placement(new String[] { ANY });

    /** Reads a word or a list of words; the schema reports a string. */
    public static final Codec<Placement> CODEC = new Codec<>()
    {
        @Override
        public Placement decode(@Nonnull BsonValue value, ExtraInfo extraInfo) {
            return Placement.of(value);
        }

        @Override
        public BsonValue encode(Placement placement, ExtraInfo extraInfo) {
            return placement != null ? placement.encode() : DEFAULT.encode();
        }

        @Override
        public Placement decodeJson(@Nonnull RawJsonReader reader, ExtraInfo extraInfo) throws IOException {
            return Placement.of(RawJsonReader.readBsonValue(reader));
        }

        @Nonnull
        @Override
        public Schema toSchema(@Nonnull SchemaContext context) {
            return new StringSchema();
        }
    };

    /** Kept for diagnostics and re-encoding. */
    private final String[] authored;

    private final boolean held;
    private final boolean worn;
    private final boolean stowed;
    private final boolean use;

    /** Named places, or empty when only keywords were written. */
    private final String[] places;

    private Placement(String[] authored)
    {
        this.authored = authored;

        boolean anyHeld = false;
        boolean anyWorn = false;
        boolean anyStowed = false;
        boolean anyUse = false;
        List<String> named = new ArrayList<>(authored.length);

        for (String word : authored)
        {
            switch (word)
            {
                case HELD -> anyHeld = true;
                case WORN -> anyWorn = true;
                case CARRIED ->
                {
                    anyHeld = true;
                    anyWorn = true;
                    anyStowed = true;
                }
                case ANY ->
                {
                    anyHeld = true;
                    anyWorn = true;
                }
                case USE -> anyUse = true;
                // A named place, matched at walk time: a host container may register after items load.
                default -> named.add(ItemPlaces.ARMOR.equals(word) ? ItemPlaces.ENGINE_ARMOR : word);
            }
        }

        this.held = anyHeld;
        this.worn = anyWorn;
        this.stowed = anyStowed;
        this.use = anyUse;
        this.places = named.toArray(new String[0]);
    }

    // ======================== READING ========================
    public static Placement of(@Nullable BsonValue authored)
    {
        if (authored == null) return DEFAULT;

        if (authored.isString())
        {
            String word = authored.asString().getValue();
            return word.isEmpty() ? DEFAULT : new Placement(new String[] { word });
        }

        if (authored.isArray())
        {
            List<String> words = new ArrayList<>();
            for (BsonValue entry : authored.asArray())
            {
                if (entry != null && entry.isString() && !entry.asString().getValue().isEmpty())
                {
                    words.add(entry.asString().getValue());
                }
            }
            return words.isEmpty() ? DEFAULT : new Placement(words.toArray(new String[0]));
        }

        return DEFAULT;
    }

    /** The document form, for a definition built in Java. */
    public BsonValue encode()
    {
        if (this.authored.length == 1) return new BsonString(this.authored[0]);

        BsonArray out = new BsonArray(this.authored.length);
        for (String word : this.authored) out.add(new BsonString(word));
        return out;
    }

    // ======================== ASKING ========================
    /** @param placeId the place the walk reported, e.g. {@code Held}, {@code engine:armor}, {@code Storage} */
    public boolean accepts(String placeId, Kind kind)
    {
        if (this.use) return false;

        boolean byKind = switch (kind)
        {
            case HELD -> this.held;
            case WORN -> this.worn;
            case STOWED -> this.stowed;
        };
        if (byKind) return true;

        for (String place : this.places)
        {
            if (place.equals(placeId)) return true;
        }
        return false;
    }

    public boolean needsStowedScan()
    {
        if (this.stowed) return true;
        for (String place : this.places)
        {
            if (ItemPlaces.isStowedPlace(place)) return true;
        }
        return false;
    }

    /** Warns about a word that names no place, listing the known ones. Not fatal. */
    public void validate(String itemId)
    {
        for (String place : this.places)
        {
            if (WornItems.registered().contains(place) || ItemPlaces.isStowedPlace(place)) continue;

            LOGGER.atWarning().log("item %s says Where: '%s', which is not a place. Known: %s,"
                + " plus the keywords Held, Worn, Carried, Any and Use",
                itemId, place, String.join(", ", ItemPlaces.names()));
        }
    }

    public String describe() {
        return String.join(" or ", this.authored);
    }

    @Override
    public String toString() {
        return "Placement{" + describe() + "}";
    }
}
