package me.antir.abilityframework.builtin.ability7.asset;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.InheritCodec;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.ArraySchema;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashSet;

/**
 * A string list that APPENDS to its parent's instead of replacing it: the {@code Labels+} field.
 * Duplicates are dropped, first occurrence wins.
 */
public final class AppendList implements InheritCodec<String[]>
{
    public static final AppendList CODEC = new AppendList();

    private AppendList() {}

    public static String[] join(String[] a, String[] b)
    {
        if (a == null || a.length == 0) return b == null ? new String[0] : b;
        if (b == null || b.length == 0) return a;
        LinkedHashSet<String> set = new LinkedHashSet<>(Arrays.asList(a));
        set.addAll(Arrays.asList(b));
        return set.toArray(String[]::new);
    }

    @Override
    public String[] decode(BsonValue value, ExtraInfo extraInfo) {
        return Codec.STRING_ARRAY.decode(value, extraInfo);
    }

    @Override
    public BsonValue encode(String[] value, ExtraInfo extraInfo) {
        return Codec.STRING_ARRAY.encode(value, extraInfo);
    }

    @Override
    public String[] decodeAndInherit(BsonDocument document, String[] parent, ExtraInfo extraInfo) {
        return parent;
    }

    @Override
    public void decodeAndInherit(BsonDocument document, String[] target, String[] parent, ExtraInfo extraInfo) {}

    @Override
    public String[] decodeAndInheritJson(RawJsonReader reader, String[] parent, ExtraInfo extraInfo) throws IOException {
        return join(parent, Codec.STRING_ARRAY.decodeJson(reader, extraInfo));
    }

    @Override
    public void decodeAndInheritJson(RawJsonReader reader, String[] target, String[] parent, ExtraInfo extraInfo) throws IOException {
        Codec.STRING_ARRAY.decodeJson(reader, extraInfo);
    }

    @Nonnull
    @Override
    public Schema toSchema(@Nonnull SchemaContext context) {
        return new ArraySchema();
    }
}
