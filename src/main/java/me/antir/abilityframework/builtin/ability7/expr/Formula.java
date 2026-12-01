package me.antir.abilityframework.builtin.ability7.expr;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.schema.config.StringSchema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import org.bson.BsonArray;
import org.bson.BsonDouble;
import org.bson.BsonString;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.util.Arrays;

/**
 * An authored number before compilation: a literal, a formula string, or a per-level table. Decoded
 * by asset codecs and compiled once the scope it lives in is known (link time).
 */
public final class Formula
{
    public static final Formula ZERO = new Formula(0f, null, null);
    public static final Formula ONE = new Formula(1f, null, null);

    public static final Codec<Formula> CODEC = new FormulaCodec();

    private final float literal;
    @Nullable
    private final String text;
    @Nullable
    private final float[] table;

    private Formula(float literal, @Nullable String text, @Nullable float[] table)
    {
        this.literal = literal;
        this.text = text;
        this.table = table;
    }

    public static Formula of(float literal) {
        return new Formula(literal, null, null);
    }

    public static Formula of(String text) {
        return new Formula(0f, text, null);
    }

    public static Formula table(float[] values) {
        return new Formula(0f, null, values);
    }

    /** From a raw JSON value. Booleans read as 0/1 so a flag field can take {@code true}. */
    public static Formula from(BsonValue value)
    {
        if (value == null || value.isNull()) return ZERO;
        if (value.isNumber()) return of((float) value.asNumber().doubleValue());
        if (value.isBoolean()) return value.asBoolean().getValue() ? ONE : ZERO;
        if (value.isString()) return of(value.asString().getValue());
        if (value.isArray())
        {
            BsonArray array = value.asArray();
            float[] values = new float[array.size()];
            for (int i = 0; i < values.length; i++)
            {
                BsonValue v = array.get(i);
                if (!v.isNumber()) throw new ExprException("a level table holds numbers only, got " + v);
                values[i] = (float) v.asNumber().doubleValue();
            }
            if (values.length == 0) throw new ExprException("empty level table");
            return table(values);
        }
        throw new ExprException("expected a number, formula or level table, got " + value.getBsonType());
    }

    public boolean isLiteral() {
        return text == null && table == null;
    }

    public float literal() {
        return literal;
    }

    /** Parses without specialising, for callers that splice the tree into something else (bundle args). */
    public Node parse(Scope scope)
    {
        if (table != null) return tableNode(scope);
        if (text != null) return ExprCompiler.parse(text, scope);
        return new Node.Num(literal);
    }

    public Expr compile(Scope scope)
    {
        if (text != null) return ExprCompiler.compile(text, scope);
        if (table != null) return ExprCompiler.compile(tableNode(scope), Arrays.toString(table));
        return Expr.of(literal);
    }

    private Node tableNode(Scope scope)
    {
        Node level = scope.resolve("Level", Symbol.S_SELF);
        if (level == null) throw new ExprException("a level table needs Level, which this scope does not have");
        return new Node.Table(table, level);
    }

    public BsonValue toBson()
    {
        if (text != null) return new BsonString(text);
        if (table != null)
        {
            BsonArray array = new BsonArray();
            for (float v : table) array.add(new BsonDouble(v));
            return array;
        }
        return new BsonDouble(literal);
    }

    @Override
    public String toString() {
        return text != null ? text : table != null ? Arrays.toString(table) : Float.toString(literal);
    }

    private static final class FormulaCodec implements Codec<Formula>
    {
        @Override
        public Formula decode(BsonValue value, ExtraInfo extraInfo) {
            return from(value);
        }

        @Override
        public BsonValue encode(Formula formula, ExtraInfo extraInfo) {
            return formula.toBson();
        }

        @Override
        public Formula decodeJson(@Nonnull RawJsonReader reader, ExtraInfo extraInfo) throws IOException {
            return from(RawJsonReader.readBsonValue(reader));
        }

        @Nonnull
        @Override
        public Schema toSchema(@Nonnull SchemaContext context) {
            return new StringSchema();
        }
    }
}
