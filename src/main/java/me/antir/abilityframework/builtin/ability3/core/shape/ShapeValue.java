package me.antir.abilityframework.builtin.ability3.core.shape;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import org.bson.BsonString;
import org.bson.BsonValue;

import java.io.IOException;

/**
 * The Shape smart field (design doc 8.6): accepts an inline shape object
 * ({"Type": "Sphere", "Radius": 2}) or a string id referencing a named shape asset
 * ("drill_bore"). Resolves once at link to the structurally-interned canonical Shape —
 * identical shapes anywhere are {@code ==}.
 */
public final class ShapeValue
{
    public static final Codec<ShapeValue> CODEC = new ShapeValueCodec();

    private String namedId;
    private Shape inline;
    private Shape resolved;

    public ShapeValue() {}

    public static ShapeValue of(Shape shape)
    {
        ShapeValue value = new ShapeValue();
        value.inline = shape;
        return value;
    }

    public static ShapeValue named(String id)
    {
        ShapeValue value = new ShapeValue();
        value.namedId = id;
        return value;
    }

    public void resolve(LinkContext ctx, String field)
    {
        resolve(ctx, field, false);
    }

    /**
     * As {@link #resolve(LinkContext, String)}, but {@code allowVariable} accepts a
     * context-variable shape (runtime charge/calculator dimensions). Owners that opt in
     * must read the shape through {@link #get(AbilityContext)}; everyone else gets a link
     * error instead of a silently-wrong static shape.
     */
    public void resolve(LinkContext ctx, String field, boolean allowVariable)
    {
        ctx.push(field);
        try
        {
            if (namedId != null)
            {
                ShapeAsset asset = ShapeAsset.byId(namedId);
                if (asset == null || asset.shape() == null)
                {
                    ctx.error("unknown shape asset '" + namedId + "'");
                    return;
                }
                resolved = asset.resolvedShape(ctx);
            }
            else if (inline != null)
            {
                inline.link(ctx);
                // A context-variable shape is a placeholder with per-execution dimensions —
                // interning it would hand its instance to unrelated static users of the key.
                resolved = inline.isContextVariable() ? inline : Shapes.intern(inline);
            }
            else ctx.error("missing shape");

            if (resolved != null && resolved.isContextVariable() && !allowVariable)
                ctx.error("a runtime (charge/calculator) shape dimension isn't supported for this field");
        }
        finally
        {
            ctx.pop();
        }
    }

    /** The canonical shape; null only if resolve failed (load already failed then). */
    public Shape get() {
        return resolved;
    }

    /**
     * The shape for this execution: static shapes return the canonical instance; a
     * context-variable shape resolves (and interns) its concrete variant against {@code ctx}.
     */
    public Shape get(AbilityContext ctx) {
        return resolved != null ? resolved.resolveVariant(ctx) : null;
    }

    private static final class ShapeValueCodec implements Codec<ShapeValue>
    {
        @Override
        public ShapeValue decode(BsonValue bsonValue, ExtraInfo extraInfo)
        {
            if (bsonValue.isString()) return named(bsonValue.asString().getValue());
            return of(AbilityRegistries.SHAPES.decode(bsonValue, extraInfo));
        }

        @Override
        public BsonValue encode(ShapeValue value, ExtraInfo extraInfo)
        {
            if (value.namedId != null) return new BsonString(value.namedId);
            return AbilityRegistries.SHAPES.encode(value.inline, extraInfo);
        }

        @Override
        public ShapeValue decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException
        {
            reader.consumeWhiteSpace();
            if (reader.peek() == '"') return named(Codec.STRING.decodeJson(reader, extraInfo));
            return of(AbilityRegistries.SHAPES.decodeJson(reader, extraInfo));
        }

        @Override
        public Schema toSchema(SchemaContext context) {
            return AbilityRegistries.SHAPES.toSchema(context);
        }
    }
}
