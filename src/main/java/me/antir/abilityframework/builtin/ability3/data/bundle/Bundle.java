package me.antir.abilityframework.builtin.ability3.data.bundle;

import com.hypixel.hytale.codec.ExtraInfo;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonDouble;
import org.bson.BsonInt32;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.Set;

/**
 * A reusable, named action template (the AAF-native bundle — compare AntirAbilities'
 * AbilityBundle). It keeps its {@code Actions} as a raw {@link BsonValue} tree plus a
 * default-params document. {@link #resolve(BsonDocument)} merges a caller's {@code Set}
 * over the defaults, substitutes every {@code "$name"} leaf with the matching param value,
 * folds any arithmetic expression document to a number, then decodes the result into a
 * concrete {@link ActionList}.
 *
 * <p>Because substitution happens on the raw BSON <em>before</em> decoding, a single param
 * can fill any typed field — a scalar ({@code "Base": "$damage"}), a string
 * ({@code "Animation": "$anim"}), or a whole sub-object ({@code "Query": "$selector"}).
 *
 * <p><b>Arithmetic.</b> A field may hold a one-key expression document whose key is an
 * {@linkplain #OPERATORS operator}; operands may be numbers, {@code "$name"} refs, or
 * nested expressions. Folded at resolve (link) time to a single number, e.g.
 * {@code {"Base": {"$mul": ["$baseDamage", "$mult"]}}}. A whole result is emitted as an int
 * so it satisfies integer fields.
 *
 * <p>Resolution is done when the referencing ability links/compiles (see
 * {@link RunBundleAction}), so the bundle's actions are inlined into the caller's compiled
 * program — there is no per-cast cost.
 */
public final class Bundle
{
    @Nonnull private final String id;
    @Nullable private final BsonValue rawActions;
    @Nullable private final BsonDocument defaultParams;

    public Bundle(@Nonnull String id, @Nullable BsonValue rawActions, @Nullable BsonDocument defaultParams)
    {
        this.id = id;
        this.rawActions = rawActions;
        this.defaultParams = defaultParams;
    }

    @Nonnull
    public String id() {
        return id;
    }

    /**
     * Resolves this bundle into a concrete {@link ActionList}, applying {@code set} over
     * the bundle defaults. Returns {@link ActionList#EMPTY} when the bundle has no actions
     * (or fails to decode). Built fresh each call — cheap, and done at link time.
     */
    @Nonnull
    public ActionList resolve(@Nullable BsonDocument set)
    {
        if (rawActions == null) return ActionList.EMPTY;

        BsonDocument merged = new BsonDocument();
        if (defaultParams != null) merged.putAll(defaultParams);
        if (set != null) merged.putAll(set);

        BsonValue substituted = substitute(rawActions, merged);
        ActionList list = ActionList.CODEC.decode(substituted, ExtraInfo.THREAD_LOCAL.get());
        return list != null ? list : ActionList.EMPTY;
    }

    /**
     * Recursively replaces {@code "$name"} string leaves with the matching param value, and
     * folds {@linkplain #isExpression arithmetic expression} documents to a single number.
     */
    @Nonnull
    private static BsonValue substitute(@Nonnull BsonValue node, @Nonnull BsonDocument params)
    {
        if (node.isString())
        {
            String value = node.asString().getValue();
            if (value.length() > 1 && value.charAt(0) == '$')
            {
                BsonValue replacement = params.get(value.substring(1));
                if (replacement != null) return replacement;
            }
            return node;
        }
        if (node.isArray())
        {
            BsonArray out = new BsonArray();
            for (BsonValue element : node.asArray()) out.add(substitute(element, params));
            return out;
        }
        if (node.isDocument())
        {
            if (isExpression(node)) return numericToBson(evaluate(node.asDocument(), params));
            BsonDocument out = new BsonDocument();
            for (Map.Entry<String, BsonValue> entry : node.asDocument().entrySet())
                out.put(entry.getKey(), substitute(entry.getValue(), params));
            return out;
        }
        return node;
    }

    /** Collects every {@code RunBundle} key statically referenced by this bundle (cycle/ref checks). */
    public void collectReferences(@Nonnull Set<String> out)
    {
        if (rawActions != null) collectReferences(rawActions, out);
    }

    private static void collectReferences(@Nonnull BsonValue node, @Nonnull Set<String> out)
    {
        if (node.isArray())
        {
            for (BsonValue e : node.asArray()) collectReferences(e, out);
        }
        else if (node.isDocument())
        {
            BsonDocument doc = node.asDocument();
            BsonValue type = doc.get("Type");
            BsonValue ref = doc.get("Bundle");
            if (type != null && type.isString() && "RunBundle".equals(type.asString().getValue())
                    && ref != null && ref.isString())
            {
                String key = ref.asString().getValue();
                if (!key.isEmpty() && key.charAt(0) != '$') out.add(key);
            }
            for (BsonValue e : doc.values()) collectReferences(e, out);
        }
    }

    // ======================== arithmetic expressions ========================

    /** The recognised compile-time expression operators. */
    public static final Set<String> OPERATORS = Set.of(
        "$add", "$sub", "$mul", "$div", "$mod", "$min", "$max",
        "$neg", "$abs", "$round", "$floor", "$ceil", "$clamp");

    /** @return true if {@code node} is a single-key document whose key is a recognised operator. */
    public static boolean isExpression(@Nullable BsonValue node)
    {
        if (node == null || !node.isDocument()) return false;
        BsonDocument doc = node.asDocument();
        return doc.size() == 1 && OPERATORS.contains(doc.keySet().iterator().next());
    }

    /** Evaluates one expression document to a double; missing/invalid operands fold to 0. */
    private static double evaluate(@Nonnull BsonDocument expr, @Nullable BsonDocument params)
    {
        String op = expr.keySet().iterator().next();
        BsonValue argsVal = expr.get(op);

        double[] a;
        if (argsVal != null && argsVal.isArray())
        {
            BsonArray arr = argsVal.asArray();
            a = new double[arr.size()];
            for (int i = 0; i < a.length; i++) a[i] = evalNumber(arr.get(i), params);
        }
        else
        {
            a = new double[]{ evalNumber(argsVal, params) };
        }
        int n = a.length;

        return switch (op)
        {
            case "$add" -> { double s = 0; for (double x : a) s += x; yield s; }
            case "$mul" -> { double s = 1; for (double x : a) s *= x; yield s; }
            case "$sub" -> { double s = n > 0 ? a[0] : 0; for (int i = 1; i < n; i++) s -= a[i]; yield s; }
            case "$div" -> { double s = n > 0 ? a[0] : 0; for (int i = 1; i < n; i++) if (a[i] != 0) s /= a[i]; yield s; }
            case "$mod" -> (n >= 2 && a[1] != 0) ? a[0] % a[1] : 0;
            case "$min" -> { double s = n > 0 ? a[0] : 0; for (int i = 1; i < n; i++) s = Math.min(s, a[i]); yield s; }
            case "$max" -> { double s = n > 0 ? a[0] : 0; for (int i = 1; i < n; i++) s = Math.max(s, a[i]); yield s; }
            case "$neg" -> n > 0 ? -a[0] : 0;
            case "$abs" -> n > 0 ? Math.abs(a[0]) : 0;
            case "$round" -> n > 0 ? Math.rint(a[0]) : 0;
            case "$floor" -> n > 0 ? Math.floor(a[0]) : 0;
            case "$ceil" -> n > 0 ? Math.ceil(a[0]) : 0;
            case "$clamp" -> n >= 3 ? Math.max(a[1], Math.min(a[2], a[0])) : (n > 0 ? a[0] : 0);
            default -> 0;
        };
    }

    /** Resolves one operand to a double: a literal number, a {@code "$name"} ref, or a nested expression. */
    private static double evalNumber(@Nullable BsonValue v, @Nullable BsonDocument params)
    {
        if (v == null) return 0.0;
        if (v.isNumber()) return v.asNumber().doubleValue();
        if (v.isString())
        {
            String s = v.asString().getValue();
            if (s.length() > 1 && s.charAt(0) == '$')
            {
                BsonValue resolved = params != null ? params.get(s.substring(1)) : null;
                return resolved != null ? evalNumber(resolved, params) : 0.0;
            }
            return 0.0;
        }
        if (isExpression(v)) return evaluate(v.asDocument(), params);
        return 0.0;
    }

    /** A whole result becomes a 32-bit int (so it satisfies the int codec); otherwise a double. */
    @Nonnull
    private static BsonValue numericToBson(double d)
    {
        if (!Double.isNaN(d) && !Double.isInfinite(d))
        {
            double r = Math.rint(d);
            if (Math.abs(d - r) < 1e-9 && r >= Integer.MIN_VALUE && r <= Integer.MAX_VALUE)
                return new BsonInt32((int) r);
        }
        return new BsonDouble(d);
    }
}
