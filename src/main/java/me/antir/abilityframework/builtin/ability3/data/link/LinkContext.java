package me.antir.abilityframework.builtin.ability3.data.link;

import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.asset.CurveAsset;
import me.antir.abilityframework.builtin.ability3.data.modifier.ModifierSet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-asset link pass state (design doc 4.1). Smart field types resolve through this:
 * names become indexes/references once, errors are collected with their JSON path and
 * fail the load — never the runtime.
 */
public final class LinkContext
{
    private final String assetId;
    private final int maxLevel;
    private final Map<String, float[]> params = new HashMap<>();
    // String-form params (literal text / asset ids / formula text). A numeric consumer
    // parses the text as an expression lazily; a string/asset-id consumer takes it verbatim.
    private final Map<String, String> stringParams = new HashMap<>();
    // Asset-level fields exposed to linking actions (e.g. the top-level "Barrier" id), so an
    // action whose own field may legitimately be empty can still validate the fallback chain.
    private final Map<String, String> hints = new HashMap<>();
    private final List<String> errors = new ArrayList<>();
    private final Deque<String> path = new ArrayDeque<>();

    /** Non-null when compiling a modifier VARIANT (design doc 4.5). */
    private final ModifierSet modifiers;

    public LinkContext(String assetId, int maxLevel)
    {
        this(assetId, maxLevel, null);
    }

    public LinkContext(String assetId, int maxLevel, ModifierSet modifiers)
    {
        this.assetId = assetId;
        this.maxLevel = Math.max(1, maxLevel);
        this.modifiers = modifiers;
    }

    public ModifierSet modifiers() {
        return modifiers;
    }

    public int maxLevel() {
        return maxLevel;
    }

    public void push(String segment)
    {
        path.addLast(segment);
    }

    public void pop()
    {
        path.pollLast();
    }

    public void error(String message)
    {
        StringBuilder sb = new StringBuilder(assetId);
        for (String segment : path) {
            sb.append('.').append(segment);
        }
        errors.add(sb.append(": ").append(message).toString());
    }

    public boolean hasErrors() {
        return !errors.isEmpty();
    }

    public List<String> errors() {
        return errors;
    }

    public void defineParam(String name, float[] baked)
    {
        if (modifiers != null) {
            // The modifier addressing surface (design doc 4.4): variants re-bake params
            // with their deltas; every "@Name" reference downstream sees the result.
            modifiers.applyToParam(name, baked);
        }
        params.put(name, baked);
    }

    /** Records a string-form param's raw declared text (literal / asset id / formula). */
    public void defineStringParam(String name, String value)
    {
        stringParams.put(name, value);
    }

    /** Returns the baked values of a named param, or null (and records an error). */
    public float[] param(String name)
    {
        float[] baked = params.get(name);
        if (baked != null) return baked;
        // A string-form param used numerically (e.g. "880 - 55 * level"): parse it as an
        // expression once, bake, apply modifier deltas (via defineParam), and cache.
        String raw = stringParams.get(name);
        if (raw != null)
        {
            ScaledFloat expr = ScaledFloat.ofExpression(raw);
            expr.resolve(this, name);
            baked = new float[maxLevel];
            for (int level = 1; level <= maxLevel; level++) baked[level - 1] = expr.get(level);
            defineParam(name, baked);
            return baked;
        }
        error("unknown param '@" + name + "'");
        return null;
    }

    /** Returns a string-form param's raw text, or null (and records an error). */
    /** The asset being linked — lets an action key per-ability state without restating the id. */
    public String assetId() {
        return assetId;
    }

    public String paramString(String name)
    {
        String raw = stringParams.get(name);
        if (raw != null) return raw;
        error("unknown string param '@" + name + "' (declare it under \"Params\" as a string)");
        return null;
    }

    /** Resolves a smart string field: a literal value, or a "@Name" string-param reference. */
    public String resolveString(String value)
    {
        if (value != null && value.length() > 1 && value.charAt(0) == '@') return paramString(value.substring(1));
        return value;
    }

    /** Exposes an asset-level field to linking actions; empty/null values are not recorded. */
    public void defineHint(String key, String value)
    {
        if (value != null && !value.isEmpty()) hints.put(key, value);
    }

    /** An asset-level hint by key, or "" when the asset doesn't declare it. */
    public String hint(String key) {
        return hints.getOrDefault(key, "");
    }

    /**
     * Interns an asset id (literal or a {@code "@Name"} string Param) against an engine
     * indexed asset map — e.g. {@code ctx.assetIndex(EntityStatType.getAssetMap(),
     * "entity stat", "Stat", statId)}. Records a link error and returns
     * {@code Integer.MIN_VALUE} on an unknown id. Runtime reads go back through the same
     * map ({@code getAsset(index)}): live lookup by interned index, so hot-reloaded assets
     * are picked up without relinking.
     */
    public int assetIndex(com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap<String, ?> map,
                          String kind, String field, String id)
    {
        String resolved = resolveString(id);
        int index = resolved != null && !resolved.isEmpty() ? map.getIndex(resolved) : Integer.MIN_VALUE;
        if (index == Integer.MIN_VALUE)
        {
            push(field);
            error("unknown " + kind + " '" + (resolved != null ? resolved : id) + "'");
            pop();
        }
        return index;
    }

    /** Returns the named curve asset, or null (and records an error). */
    public CurveAsset curve(String id)
    {
        CurveAsset curve = AbilitiesModule.getCurveAssets(id);
        if (curve == null) error("unknown curve '" + id + "'");
        return curve;
    }

}
