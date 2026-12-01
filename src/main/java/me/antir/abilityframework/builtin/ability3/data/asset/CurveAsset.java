package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.codec.AssetCodecMapCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.data.expr.Expr;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Named progression curve (design doc 4.3): either an expression over level/maxLevel
 * or sparse keyframes with Step/Linear/Smooth interpolation. Referenced from any
 * ScaledFloat field by id; id comes from the file name.
 */
public class CurveAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, CurveAsset>>
{
    public enum Interpolate
    {
        Step,
        Linear,
        Smooth;

        public static final EnumCodec<Interpolate> CODEC = new EnumCodec<>(Interpolate.class);
    }

    public static final BuilderCodec<CurveAsset> CODEC = BuilderCodec.builder(CurveAsset.class, CurveAsset::new)
        .append(new KeyedCodec<>("Expr", Codec.STRING), (a, v) -> a.expression = v, a -> a.expression)
        .documentation("Expression over level/maxLevel, e.g. \"10 * pow(1.12, level - 1)\".")
        .add()
        .append(new KeyedCodec<>("Keyframes", new MapCodec<>(Codec.FLOAT, LinkedHashMap::new)),
            (a, v) -> a.keyframes = v, a -> a.keyframes)
        .documentation("Sparse level -> value breakpoints, e.g. {\"1\": 1, \"4\": 2, \"6\": 3}.")
        .add()
        .append(new KeyedCodec<>("Interpolate", Interpolate.CODEC), (a, v) -> a.interpolate = v, a -> a.interpolate)
        .add()
        .afterDecode(CurveAsset::compile)
        .build();

    /** Store codec: dispatches on "Type" (defaulting to Curve) and owns id/data wiring. */
    public static final AssetCodecMapCodec<String, CurveAsset> MAP_CODEC = new AssetCodecMapCodec<>(
        Codec.STRING,
        (a, v) -> a.id = v, a -> a.id,
        (a, v) -> a.data = v, a -> a.data,
        true);

    static
    {
        MAP_CODEC.register("Curve", CurveAsset.class, CODEC);
    }

    private String id;
    private AssetExtraInfo.Data data;
    private String expression;
    private Map<String, Float> keyframes;
    private Interpolate interpolate = Interpolate.Linear;

    private Expr compiledExpr;
    private double[] keyLevels;
    private double[] keyValues;
    private String compileError;

    /** The indexed map of all loaded curve assets. */
    public static IndexedLookupTableAssetMap<String, CurveAsset> getAssetMap() {
        return AbilitiesModule.getCurveAssetMap();
    }

    @Override
    public String getId() {
        return id;
    }

    /** Inert replacement installed when a curve file is removed (indexed slots persist). */
    public static CurveAsset getUnknownFor(String id)
    {
        CurveAsset asset = new CurveAsset();
        asset.id = id;
        asset.compileError = "curve '" + id + "' was removed";
        return asset;
    }

    private void compile()
    {
        compiledExpr = null;
        keyLevels = null;
        keyValues = null;
        compileError = null;
        if (expression != null) {
            try {
                compiledExpr = Expr.parse(expression);
            } catch (IllegalArgumentException e) {
                compileError = e.getMessage();
            }
            return;
        }
        if (keyframes != null && !keyframes.isEmpty()) {
            java.util.TreeMap<Double, Double> sorted = new java.util.TreeMap<>();
            for (Map.Entry<String, Float> entry : keyframes.entrySet()) {
                try {
                    sorted.put(Double.parseDouble(entry.getKey()), (double) entry.getValue());
                } catch (NumberFormatException e) {
                    compileError = "keyframe key '" + entry.getKey() + "' is not a number";
                    return;
                }
            }
            keyLevels = new double[sorted.size()];
            keyValues = new double[sorted.size()];
            int i = 0;
            for (Map.Entry<Double, Double> entry : sorted.entrySet()) {
                keyLevels[i] = entry.getKey();
                keyValues[i] = entry.getValue();
                i++;
            }
            return;
        }
        compileError = "curve needs either \"Expr\" or \"Keyframes\"";
    }

    /** Null when the curve is usable, otherwise a human-readable reason. */
    public String validateError() {
        return compileError;
    }

    public double evaluate(double level, double maxLevel)
    {
        if (compiledExpr != null) return compiledExpr.eval(level, maxLevel);
        if (keyLevels == null || keyLevels.length == 0) return 0.0;
        if (level <= keyLevels[0]) return keyValues[0];
        int last = keyLevels.length - 1;
        if (level >= keyLevels[last]) return keyValues[last];
        int hi = 1;
        while (keyLevels[hi] < level) hi++;
        int lo = hi - 1;
        if (interpolate == Interpolate.Step) return keyValues[lo];
        double t = (level - keyLevels[lo]) / (keyLevels[hi] - keyLevels[lo]);
        if (interpolate == Interpolate.Smooth) t = t * t * (3.0 - 2.0 * t);
        return keyValues[lo] + (keyValues[hi] - keyValues[lo]) * t;
    }
}
