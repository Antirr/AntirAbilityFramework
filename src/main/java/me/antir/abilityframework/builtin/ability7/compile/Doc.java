package me.antir.abilityframework.builtin.ability7.compile;

import me.antir.abilityframework.builtin.ability7.expr.ExprException;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.Set;

/**
 * A strict reader over a merged move/entity document. Every key read is remembered; {@link #finish}
 * reports the ones nobody read, so a typo is a load error instead of a silently ignored field.
 */
final class Doc
{
    private final BsonDocument doc;
    private final Linker linker;
    private final Set<String> seen = new HashSet<>();

    Doc(@Nullable BsonDocument doc, Linker linker)
    {
        this.doc = doc != null ? doc : new BsonDocument();
        this.linker = linker;
    }

    boolean has(String key) {
        return doc.containsKey(key) && !doc.get(key).isNull();
    }

    @Nullable
    BsonValue raw(String key)
    {
        seen.add(key);
        BsonValue v = doc.get(key);
        return v == null || v.isNull() ? null : v;
    }

    @Nullable
    BsonDocument doc(String key)
    {
        BsonValue v = raw(key);
        if (v == null) return null;
        if (!v.isDocument())
        {
            linker.error(key + " must be an object");
            return null;
        }
        return v.asDocument();
    }

    @Nullable
    Formula formula(String key)
    {
        BsonValue v = raw(key);
        if (v == null) return null;
        try
        {
            return Formula.from(v);
        }
        catch (ExprException e)
        {
            linker.error(key + ": " + e.getMessage());
            return null;
        }
    }

    @Nullable
    String str(String key)
    {
        BsonValue v = raw(key);
        if (v == null) return null;
        if (!v.isString())
        {
            linker.error(key + " must be a string");
            return null;
        }
        return v.asString().getValue();
    }

    float num(String key, float fallback)
    {
        BsonValue v = raw(key);
        if (v == null) return fallback;
        if (!v.isNumber())
        {
            linker.error(key + " must be a number");
            return fallback;
        }
        return (float) v.asNumber().doubleValue();
    }

    boolean bool(String key, boolean fallback)
    {
        BsonValue v = raw(key);
        if (v == null) return fallback;
        if (!v.isBoolean())
        {
            linker.error(key + " must be true or false");
            return fallback;
        }
        return v.asBoolean().getValue();
    }

    int integer(String key, int fallback)
    {
        BsonValue v = raw(key);
        if (v == null) return fallback;
        if (!v.isNumber())
        {
            linker.error(key + " must be a whole number");
            return fallback;
        }
        return v.asNumber().intValue();
    }

    String[] strings(String key)
    {
        BsonValue v = raw(key);
        if (v == null) return new String[0];
        if (v.isString()) return new String[] { v.asString().getValue() };
        if (!v.isArray())
        {
            linker.error(key + " must be a list of strings");
            return new String[0];
        }
        String[] out = new String[v.asArray().size()];
        for (int i = 0; i < out.length; i++)
        {
            BsonValue x = v.asArray().get(i);
            out[i] = x.isString() ? x.asString().getValue() : "";
        }
        return out;
    }

    void finish()
    {
        for (String key : doc.keySet())
        {
            if (!seen.contains(key) && !key.startsWith("$")) linker.error("unknown key '" + key + "'");
        }
    }
}
