package me.antir.abilityframework.builtin.ability3.data.CodecResolvers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import org.bson.BsonString;
import org.bson.BsonValue;

import java.io.IOException;

/**
 * One entry of an ability's {@code Params} table (design doc 4.3/4.4). A param is either a
 * numeric {@link ScaledFloat} (constant / array / formula / curve reference) or a literal
 * STRING — and the difference is the JSON form, not a separate key:
 * <pre>
 *   "Params": {
 *     "DomainCost": "880 - 55 * level",   // string form, used numerically via @DomainCost
 *     "ChargeMin":  2.0,                   // numeric form
 *     "OpenAnim":   "Interact",            // string form, used as a literal via @OpenAnim
 *     "OpenSound":  "SFX_Portal_Neutral_Open" // string form, interned as an asset id
 *   }
 * </pre>
 *
 * <p>A JSON string is stored verbatim (NOT parsed as an expression at decode), so a literal
 * like {@code "Interact"} survives. The CONSUMER decides how to read it: a numeric field
 * ({@code "@DomainCost"}) parses it as an expression lazily ({@link LinkContext#param}); a
 * plain string field ({@code "@OpenAnim"}) or an asset-id field ({@code "@OpenSound"})
 * takes it verbatim ({@link LinkContext#paramString}). Numbers/arrays/objects only ever
 * resolve numerically.
 */
public final class ParamValue
{
    public static final Codec<ParamValue> CODEC = new ParamValueCodec();

    private final ScaledFloat numeric;
    private final String literal;

    private ParamValue(ScaledFloat numeric, String literal)
    {
        this.numeric = numeric;
        this.literal = literal;
    }

    public static ParamValue ofNumeric(ScaledFloat numeric) {
        return new ParamValue(numeric, null);
    }

    public static ParamValue ofString(String literal) {
        return new ParamValue(null, literal);
    }

    /** True when this param was declared as a JSON string (literal / asset id / formula text). */
    public boolean isString() {
        return literal != null;
    }

    /** The raw declared string (only for the string form). */
    public String string() {
        return literal;
    }

    /** The numeric value (only for the numeric form). */
    public ScaledFloat numeric() {
        return numeric;
    }

    private static final class ParamValueCodec implements Codec<ParamValue>
    {
        @Override
        public ParamValue decode(BsonValue bsonValue, ExtraInfo extraInfo)
        {
            if (bsonValue.isString()) return ofString(bsonValue.asString().getValue());
            // A JSON boolean is kept as "true"/"false" text so a LinkedBool field can read it via @ref.
            if (bsonValue.isBoolean()) return ofString(Boolean.toString(bsonValue.asBoolean().getValue()));
            return ofNumeric(ScaledFloat.CODEC.decode(bsonValue, extraInfo));
        }

        @Override
        public BsonValue encode(ParamValue value, ExtraInfo extraInfo)
        {
            if (value.literal != null) return new BsonString(value.literal);
            return ScaledFloat.CODEC.encode(value.numeric, extraInfo);
        }

        @Override
        public ParamValue decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException
        {
            reader.consumeWhiteSpace();
            // A JSON string is a literal param; everything else is numeric (ScaledFloat
            // also accepts a bare string, but we must NOT let it parse "Interact" as a formula).
            int c = reader.peek();
            if (c == '"') return ofString(Codec.STRING.decodeJson(reader, extraInfo));
            // A JSON boolean is kept as "true"/"false" text (read by LinkedBool fields via @ref).
            if (c == 't' || c == 'f') return ofString(Boolean.toString(Codec.BOOLEAN.decodeJson(reader, extraInfo)));
            return ofNumeric(ScaledFloat.CODEC.decodeJson(reader, extraInfo));
        }

        @Override
        public Schema toSchema(SchemaContext context) {
            return Codec.STRING.toSchema(context);
        }
    }
}
