package me.antir.abilityframework.builtin.ability3.data.calc;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.bson.BsonString;
import org.bson.BsonValue;

import java.io.IOException;

/**
 * A calculator reference field (design doc 4.6). Two JSON forms:
 * a string ({@code "FireSpellDamage"}) resolved against {@link Calculators} at link time,
 * or an inline object ({@code {"Type": "Stat", ...}}) decoded through
 * {@code AbilityRegistries.CALCULATORS}. Absent fields stay {@code null} — callers treat
 * a null ref as "no calculator".
 */
public final class CalculatorRef
{
    public static final Codec<CalculatorRef> CODEC = new RefCodec();

    private final String name;
    private Calculator calculator;

    private CalculatorRef(String name, Calculator calculator)
    {
        this.name = name;
        this.calculator = calculator;
    }

    public static CalculatorRef named(String name) {
        return new CalculatorRef(name, null);
    }

    public static CalculatorRef inline(Calculator calculator) {
        return new CalculatorRef(null, calculator);
    }

    /** Resolves the named form / links the inline form. Errors are recorded, never thrown. */
    public void resolve(LinkContext ctx, String field)
    {
        ctx.push(field);
        try
        {
            if (name != null)
            {
                calculator = Calculators.get(name);
                if (calculator == null)
                {
                    ctx.error("unknown calculator '" + name + "' (register it via Calculators.register)");
                    return;
                }
            }
            if (calculator != null && name == null) calculator.link(ctx);
        }
        finally
        {
            ctx.pop();
        }
    }

    /** The resolved scalar; 1 (neutral) if resolution failed — link errors already failed the load. */
    public float compute(AbilityContext ctx, Ref<EntityStore> target) {
        return calculator != null ? calculator.compute(ctx, target) : 1.0f;
    }

    private static final class RefCodec implements Codec<CalculatorRef>
    {
        @Override
        public CalculatorRef decode(BsonValue bsonValue, ExtraInfo extraInfo)
        {
            if (bsonValue.isString()) return named(bsonValue.asString().getValue());
            return inline(AbilityRegistries.CALCULATORS.decode(bsonValue, extraInfo));
        }

        @Override
        public BsonValue encode(CalculatorRef value, ExtraInfo extraInfo)
        {
            if (value.name != null) return new BsonString(value.name);
            return AbilityRegistries.CALCULATORS.encode(value.calculator, extraInfo);
        }

        @Override
        public CalculatorRef decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException
        {
            reader.consumeWhiteSpace();
            if (reader.peek() == '"') return named(Codec.STRING.decodeJson(reader, extraInfo));
            return inline(AbilityRegistries.CALCULATORS.decodeJson(reader, extraInfo));
        }

        @Override
        public Schema toSchema(SchemaContext context) {
            return Codec.STRING.toSchema(context);
        }
    }
}
