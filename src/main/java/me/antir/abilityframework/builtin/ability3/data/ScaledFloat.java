package me.antir.abilityframework.builtin.ability3.data;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import me.antir.abilityframework.builtin.ability3.data.calc.ExpressionCalculator;
import me.antir.abilityframework.builtin.ability3.data.expr.Expr;
import me.antir.abilityframework.builtin.ability3.data.asset.CurveAsset;
import me.antir.abilityframework.builtin.ability3.data.calc.CalculatorRef;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.bson.BsonArray;
import org.bson.BsonDouble;
import org.bson.BsonString;
import org.bson.BsonValue;

import java.io.IOException;

/**
 * A per-level tuning value (design doc 4.3). Accepts four JSON forms — constant,
 * explicit array, inline formula, curve/param reference — all baked to one float[]
 * at link time. The runtime only ever indexes the baked array.
 *
 * <p>A formula that mentions a runtime variable ({@code charge}, {@code chargeLevel},
 * {@code targets} — e.g. {@code "6 + 2 * chargeLevel"}) can't bake: it becomes a
 * runtime {@code Expression} calculator instead (CALC form), evaluated per execution
 * through {@link #value(AbilityContext)}. Fields read without a context see 0.
 */
public final class ScaledFloat
{
    private enum Form
    {
        CONSTANT, ARRAY, EXPR, REF, CALC
    }

    public static final Codec<ScaledFloat> CODEC = new LevelScaledCodec();

    private Form form = Form.CONSTANT;
    private float constant;
    private float[] array;
    private String expression;
    // REF form: exactly one of curve/param set; scale/offset apply at use site.
    private String curve;
    private String param;
    private float scale = 1.0f;
    private float offset = 0.0f;
    // CALC form: a runtime calculator; the value exists only where an AbilityContext does.
    private CalculatorRef calculator;

    private float[] baked;

    public ScaledFloat()
    {
    }

    public static ScaledFloat of(float value)
    {
        ScaledFloat v = new ScaledFloat();
        v.form = Form.CONSTANT;
        v.constant = value;
        return v;
    }

    /** Code-side equivalent of the JSON array form. */
    public static ScaledFloat ofLevels(float... values) {
        return ofArray(values);
    }

    /** Code-side equivalent of the JSON formula form, e.g. {@code "20 + 5 * level"}. */
    public static ScaledFloat ofExpression(String expression) {
        return fromString(expression);
    }

    /** Code-side equivalent of the JSON {@code {"Curve": id, "Scale", "Offset"}} form. */
    public static ScaledFloat ofCurve(String curveId, float scale, float offset)
    {
        ScaledFloat v = new ScaledFloat();
        v.form = Form.REF;
        v.curve = curveId;
        v.scale = scale;
        v.offset = offset;
        return v;
    }

    /** Code-side equivalent of the JSON {@code "@Name"} param reference. */
    public static ScaledFloat ofParam(String paramName)
    {
        ScaledFloat v = new ScaledFloat();
        v.form = Form.REF;
        v.param = paramName;
        return v;
    }

    /** Code-authoring: a per-level table (index 0 = level 1), matching a JSON array like [1,1,2,3]. */
    public static ScaledFloat perLevel(float... values) {
        return ofArray(values);
    }

    private static ScaledFloat ofArray(float[] values)
    {
        ScaledFloat v = new ScaledFloat();
        v.form = Form.ARRAY;
        v.array = values;
        return v;
    }

    private static ScaledFloat fromString(String s)
    {
        ScaledFloat v = new ScaledFloat();
        String trimmed = s.trim();
        // A bare "@Name" is a param reference; anything else containing '@' (e.g.
        // "@ChargeSeconds * 3") is a formula whose "@Name" tokens bind params at bake time.
        if (trimmed.startsWith("@") && isIdentifier(trimmed.substring(1))) {
            v.form = Form.REF;
            v.param = trimmed.substring(1);
        } else {
            v.form = Form.EXPR;
            v.expression = s;
        }
        return v;
    }

    private static boolean isIdentifier(String s)
    {
        if (s.isEmpty() || (!Character.isLetter(s.charAt(0)) && s.charAt(0) != '_')) return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_') return false;
        }
        return true;
    }

    /** Bakes the per-level values. Errors are recorded on the context; never thrown. */
    public void resolve(LinkContext ctx, String field)
    {
        ctx.push(field);
        try {
            if (form == Form.CALC) {
                if (calculator != null) calculator.resolve(ctx, "Calculator");
                else ctx.error("calculator form needs \"Calculator\"");
                return;
            }
            int max = ctx.maxLevel();
            baked = new float[max];
            switch (form) {
                case CONSTANT -> java.util.Arrays.fill(baked, constant);
                case ARRAY -> {
                    if (array == null || array.length == 0) {
                        ctx.error("empty level array");
                        return;
                    }
                    for (int i = 0; i < max; i++) {
                        baked[i] = array[Math.min(i, array.length - 1)];
                    }
                }
                case EXPR -> {
                    try {
                        if (RUNTIME_VAR.matcher(expression).find()) {
                            // The formula reads cast-time state (charge/chargeLevel/targets/tick):
                            // there is no per-level constant to bake, so the whole value becomes
                            // a runtime Expression calculator — identical to authoring the inline
                            // {"Type": "Expression"} object, but writable as a plain string.
                            // Read it through value(ctx); a context-free get() sees 0.
                            if (expression.indexOf('@') >= 0) {
                                ctx.error("an expression using runtime variables (charge/chargeLevel/targets/tick) can't also reference @Params");
                                return;
                            }
                            form = Form.CALC;
                            calculator = CalculatorRef.inline(ExpressionCalculator.of(expression));
                            baked = null;
                            calculator.resolve(ctx, "Expr");
                            return;
                        }
                        if (expression.indexOf('@') < 0) {
                            Expr expr = Expr.parse(expression);
                            for (int level = 1; level <= max; level++) {
                                baked[level - 1] = (float) expr.eval(level, max);
                            }
                        } else if (!bakeParamExpression(ctx, max)) {
                            return;
                        }
                    } catch (IllegalArgumentException e) {
                        ctx.error(e.getMessage());
                    }
                }
                case REF -> {
                    if (param != null) {
                        float[] values = ctx.param(param);
                        if (values != null) {
                            for (int i = 0; i < max; i++) {
                                baked[i] = values[Math.min(i, values.length - 1)] * scale + offset;
                            }
                        }
                    } else if (curve != null) {
                        CurveAsset asset = ctx.curve(curve);
                        if (asset != null) {
                            String invalid = asset.validateError();
                            if (invalid != null) {
                                ctx.error("curve '" + curve + "' is invalid: " + invalid);
                                return;
                            }
                            for (int level = 1; level <= max; level++) {
                                baked[level - 1] = (float) (asset.evaluate(level, max) * scale + offset);
                            }
                        }
                    } else {
                        ctx.error("reference form needs either \"Curve\" or \"Param\"");
                    }
                }
            }
        } finally {
            ctx.pop();
        }
    }

    /**
     * Bakes a formula containing "@Name" param references (e.g. "@ChargeSeconds * 3"):
     * each distinct name becomes an extra expression variable bound to the param's
     * per-level baked value. Returns false when a referenced param is unknown (the
     * lookup records the error).
     */
    private boolean bakeParamExpression(LinkContext ctx, int max)
    {
        java.util.regex.Matcher m = PARAM_REF.matcher(expression);
        java.util.List<String> names = new java.util.ArrayList<>(2);
        while (m.find()) {
            if (!names.contains(m.group(1))) names.add(m.group(1));
        }
        float[][] paramValues = new float[names.size()][];
        for (int i = 0; i < names.size(); i++) {
            float[] values = ctx.param(names.get(i));
            if (values == null) return false;
            paramValues[i] = values;
        }
        String[] vars = new String[2 + names.size()];
        vars[0] = "level";
        vars[1] = "maxLevel";
        for (int i = 0; i < names.size(); i++) {
            vars[2 + i] = names.get(i);
        }
        Expr expr = Expr.parse(PARAM_REF.matcher(expression).replaceAll("$1"), vars);
        double[] env = new double[vars.length];
        for (int level = 1; level <= max; level++) {
            env[0] = level;
            env[1] = max;
            for (int i = 0; i < paramValues.length; i++) {
                env[2 + i] = paramValues[i][Math.min(level - 1, paramValues[i].length - 1)];
            }
            baked[level - 1] = (float) expr.eval(env);
        }
        return true;
    }

    private static final java.util.regex.Pattern PARAM_REF =
        java.util.regex.Pattern.compile("@([A-Za-z_][A-Za-z0-9_]*)");

    /** Runtime expression variables — their presence makes an EXPR string context-dependent. */
    private static final java.util.regex.Pattern RUNTIME_VAR =
        java.util.regex.Pattern.compile("\\b(chargeLevel|charge|targets|tick)\\b");

    /** Baked lookup; levels clamp into [1, maxLevel]. */
    public float get(int level)
    {
        // A CALC value has no baked table (it needs an AbilityContext), so a context-free
        // get() reads as the neutral 0 — exactly like an unlinked non-constant field. Read
        // CALC through ctx.scaled(...) / value(ctx) to actually evaluate the calculator.
        if (baked == null) {
            // Defensive: an unlinked field. Constants still behave; everything else is 0.
            return form == Form.CONSTANT ? constant : 0.0f;
        }
        int index = level - 1;
        if (index < 0) {
            index = 0;
        } else if (index >= baked.length) {
            index = baked.length - 1;
        }
        return baked[index];
    }

    /** Context-aware read: evaluates the CALC form against {@code ctx}, else the baked per-level value. */
    public float value(AbilityContext ctx)
    {
        return form == Form.CALC ? (calculator != null ? calculator.compute(ctx, null) : 0.0f) : get(ctx.level);
    }

    /** True when this value is calculator-backed (context-dependent) rather than baked per-level. */
    public boolean isCalculator()
    {
        return form == Form.CALC;
    }

    /**
     * Multiplies the baked values in place. Compiler-only, used on a variant's CLONED
     * decoded objects (e.g. CooldownScale) — never on a shared asset's originals.
     */
    public void scaleBaked(float factor)
    {
        if (baked != null) {
            for (int i = 0; i < baked.length; i++) {
                baked[i] *= factor;
            }
        } else if (form == Form.CONSTANT) {
            constant *= factor;
        }
    }

    /** Validates the baked values, recording an error if any falls outside [min, max]. */
    public void validateRange(LinkContext ctx, String field, float min, float max)
    {
        if (baked == null) return;
        for (int i = 0; i < baked.length; i++) {
            if (baked[i] < min || baked[i] > max) {
                ctx.push(field);
                ctx.error("value " + baked[i] + " at level " + (i + 1) + " is outside [" + min + ", " + max + "]");
                ctx.pop();
                return;
            }
        }
    }

    // Codec for the {"Curve"/"Param", "Scale", "Offset"} object form.
    private static final BuilderCodec<ScaledFloat> OBJECT_CODEC = BuilderCodec.builder(ScaledFloat.class, ScaledFloat::new)
        .append(new KeyedCodec<>("Curve", Codec.STRING), (v, s) -> v.curve = s, v -> v.curve)
        .documentation("Id of a curve asset (curves/*.json) providing the per-level values.")
        .add()
        .append(new KeyedCodec<>("Param", Codec.STRING), (v, s) -> v.param = s, v -> v.param)
        .documentation("Name of an ability Params entry providing the per-level values.")
        .add()
        .<Float>append(new KeyedCodec<>("Scale", Codec.FLOAT), (v, s) -> v.scale = s, v -> v.scale)
        .add()
        .<Float>append(new KeyedCodec<>("Offset", Codec.FLOAT), (v, s) -> v.offset = s, v -> v.offset)
        .add()
        .append(new KeyedCodec<>("Calculator", CalculatorRef.CODEC), (v, s) -> v.calculator = s, v -> v.calculator)
        .documentation("Runtime calculator — makes this a context-dependent value, readable only where an AbilityContext exists (ctx.scaled).")
        .add()
        .afterDecode(v -> v.form = v.calculator != null ? Form.CALC : Form.REF)
        .build();

    private static final class LevelScaledCodec implements Codec<ScaledFloat>
    {
        @Override
        public ScaledFloat decode(BsonValue bsonValue, ExtraInfo extraInfo)
        {
            if (bsonValue.isNumber()) return of((float) bsonValue.asNumber().doubleValue());
            if (bsonValue.isString()) return fromString(bsonValue.asString().getValue());
            if (bsonValue.isArray()) {
                BsonArray bsonArray = bsonValue.asArray();
                float[] values = new float[bsonArray.size()];
                for (int i = 0; i < values.length; i++) {
                    values[i] = (float) bsonArray.get(i).asNumber().doubleValue();
                }
                return ofArray(values);
            }
            if (bsonValue.isDocument()) return decodeObject(bsonValue, extraInfo);
            throw new IllegalArgumentException("expected number, array, string, or object for level-scaled value");
        }

        /**
         * Object form: the {@code {"Curve"/"Param"/"Calculator", "Scale", "Offset"}} tuning object, OR — as a
         * shorthand — a bare inline calculator ({@code {"Type": ...}}, the SAME polymorphic form
         * {@link CalculatorRef} accepts). The shorthand lets any {@code ScaledFloat} field carry a runtime
         * calculator (e.g. {@code {"Type": "ArcaneData", "Key": "Output"}}) without the explicit "Calculator"
         * wrapper, so calculator fields author identically whether they're a {@link CalculatorRef} or a
         * {@code ScaledFloat}.
         */
        private static ScaledFloat decodeObject(BsonValue bsonValue, ExtraInfo extraInfo)
        {
            if (bsonValue.asDocument().containsKey("Type"))
            {
                ScaledFloat v = new ScaledFloat();
                v.calculator = CalculatorRef.CODEC.decode(bsonValue, extraInfo);
                v.form = Form.CALC;
                return v;
            }
            return OBJECT_CODEC.decode(bsonValue, extraInfo);
        }

        @Override
        public BsonValue encode(ScaledFloat value, ExtraInfo extraInfo)
        {
            return switch (value.form) {
                case CONSTANT -> new BsonDouble(value.constant);
                case ARRAY -> {
                    BsonArray bsonArray = new BsonArray();
                    for (float v : value.array) {
                        bsonArray.add(new BsonDouble(v));
                    }
                    yield bsonArray;
                }
                case EXPR -> new BsonString(value.expression);
                case REF -> value.param != null && value.scale == 1.0f && value.offset == 0.0f
                    ? new BsonString("@" + value.param)
                    : OBJECT_CODEC.encode(value, extraInfo);
                case CALC -> OBJECT_CODEC.encode(value, extraInfo);
            };
        }

        @Override
        public ScaledFloat decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException
        {
            reader.consumeWhiteSpace();
            int c = reader.peek();
            if (c == '"') return fromString(Codec.STRING.decodeJson(reader, extraInfo));
            if (c == '[') return ofArray(Codec.FLOAT_ARRAY.decodeJson(reader, extraInfo));
            // Read the object generically, then share the one dispatch in decode() so the bare-calculator
            // shorthand ({"Type": ...}) is honoured on the streaming path too (not just via decode(BsonValue)).
            if (c == '{') return decode(RawJsonReader.readBsonValue(reader), extraInfo);
            return of(Codec.FLOAT.decodeJson(reader, extraInfo));
        }

        @Override
        public Schema toSchema(SchemaContext context) {
            return Codec.DOUBLE.toSchema(context);
        }
    }
}
