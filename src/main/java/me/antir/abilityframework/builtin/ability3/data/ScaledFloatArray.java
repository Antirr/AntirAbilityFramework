package me.antir.abilityframework.builtin.ability3.data;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.bson.BsonValue;

import java.io.IOException;

/**
 * A JSON list of numbers where EACH ELEMENT is a full {@link ScaledFloat} — so a
 * threshold/size list may mix literals, {@code "@Param"} references and inline formulas:
 *
 * <pre>"Thresholds": [ "@TierOne", 3.0, "@TierOne + @TierOne" ]</pre>
 *
 * <p>Unlike a bare {@code ScaledFloat} (which bakes a per-LEVEL table), the array bakes one
 * CONSTANT float per element, evaluated at level 1 — the list itself is level-independent
 * (it hoists to move/slot metadata and the client charge profile, which take plain numbers).
 * A calculator element is rejected at link (no AbilityContext exists here).
 */
public final class ScaledFloatArray
{
    public static final ScaledFloatArray EMPTY = new ScaledFloatArray(new ScaledFloat[0]);

    public static final Codec<ScaledFloatArray> CODEC = new ArrayFormCodec();

    private final ScaledFloat[] elements;
    private float[] baked;
    private boolean anyRuntime;

    private ScaledFloatArray(ScaledFloat[] elements)
    {
        this.elements = elements;
    }

    /** Code-authoring: a fixed list of literals (matches a JSON array like [1, 2, 3]). */
    public static ScaledFloatArray of(float... values)
    {
        ScaledFloat[] elements = new ScaledFloat[values.length];
        for (int i = 0; i < values.length; i++) elements[i] = ScaledFloat.of(values[i]);
        ScaledFloatArray array = new ScaledFloatArray(elements);
        array.baked = values.clone();
        return array;
    }

    /**
     * Resolves every element and bakes the level-1 value of each. Errors (unknown param,
     * calculator element) are recorded on the context, never thrown.
     */
    public void resolve(LinkContext ctx, String field)
    {
        resolve(ctx, field, false);
    }

    /**
     * As {@link #resolve(LinkContext, String)}, but {@code allowRuntime} lets elements be
     * runtime values (a calculator, or a formula over charge/chargeLevel/targets). Such an
     * element has no baked constant ({@link #values()} reads 0 there) — the owner must read
     * it per execution via {@link #value(AbilityContext, int)}.
     */
    public void resolve(LinkContext ctx, String field, boolean allowRuntime)
    {
        baked = new float[elements.length];
        for (int i = 0; i < elements.length; i++)
        {
            String at = field + "[" + i + "]";
            elements[i].resolve(ctx, at);
            if (elements[i].isCalculator())
            {
                if (!allowRuntime)
                {
                    ctx.push(at);
                    ctx.error("a runtime (calculator/charge) value can't be used in this number list (no AbilityContext at link)");
                    ctx.pop();
                }
                else anyRuntime = true;
                continue;
            }
            baked[i] = elements[i].get(1);
        }
    }

    /** True when any element is runtime-dependent (only possible after a resolve with allowRuntime). */
    public boolean anyRuntime()
    {
        return anyRuntime;
    }

    /** True when element {@code i} is runtime-dependent. */
    public boolean isRuntime(int i)
    {
        return elements[i].isCalculator();
    }

    /** Per-execution element read: runtime elements evaluate against {@code ctx}, static ones stay their baked level-1 constant. */
    public float value(AbilityContext ctx, int i)
    {
        return elements[i].isCalculator() ? elements[i].value(ctx) : baked[i];
    }

    /** The baked level-1 values (empty until {@link #resolve} runs). */
    public float[] values()
    {
        return baked != null ? baked : new float[0];
    }

    public int length()
    {
        return elements.length;
    }

    public boolean isEmpty()
    {
        return elements.length == 0;
    }

    private static final class ArrayFormCodec implements Codec<ScaledFloatArray>
    {
        private final ArrayCodec<ScaledFloat> inner = new ArrayCodec<>(ScaledFloat.CODEC, ScaledFloat[]::new);

        @Override
        public ScaledFloatArray decode(BsonValue bsonValue, ExtraInfo extraInfo)
        {
            return new ScaledFloatArray(inner.decode(bsonValue, extraInfo));
        }

        @Override
        public BsonValue encode(ScaledFloatArray value, ExtraInfo extraInfo)
        {
            return inner.encode(value.elements, extraInfo);
        }

        @Override
        public ScaledFloatArray decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException
        {
            reader.consumeWhiteSpace();
            return new ScaledFloatArray(inner.decodeJson(reader, extraInfo));
        }

        @Override
        public Schema toSchema(SchemaContext context)
        {
            return inner.toSchema(context);
        }
    }
}
