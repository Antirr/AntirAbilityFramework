package me.antir.abilityframework.builtin.ability7.compile;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import me.antir.abilityframework.builtin.ability7.expr.Builtins;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Declared vars: mutable numbers on an ability instance (kept across casts, saved with the player)
 * or on an owned entity. A var is a number (its initial value) or a bank:
 *
 * <pre>
 * "Vars": { "Hits": 0,
 *           "Output": { "Initial": 0, "Min": 0, "Max": 5, "Decay": 0.5, "DecayDelay": 3, "Display": "server.x.output" } }
 * </pre>
 * Writes are clamped to {@code Min..Max}. {@code Decay} moves an ability var back toward its initial
 * value by that much per second once {@code DecayDelay} seconds have passed since it last changed.
 * {@code Display} names the var for a host HUD to draw as a meter (text or a {@code server.} key);
 * a var without one is never shown.
 */
public final class VarTable
{
    public static final VarTable EMPTY = new VarTable(new String[0], new float[0], new float[0], new float[0], new float[0], new float[0], new String[0]);

    public final String[] names;
    public final float[] initial;
    public final float[] min;
    public final float[] max;
    /** Per second toward {@link #initial}; 0 = keeps its value. */
    public final float[] decay;
    public final float[] decayDelay;
    /** The meter label a HUD draws the var under; null = not shown. */
    public final String[] display;
    public final boolean anyDecay;

    private VarTable(String[] names, float[] initial, float[] min, float[] max, float[] decay, float[] decayDelay, String[] display)
    {
        this.display = display;
        this.names = names;
        this.initial = initial;
        this.min = min;
        this.max = max;
        this.decay = decay;
        this.decayDelay = decayDelay;
        boolean any = false;
        for (float d : decay) any |= d > 0f;
        this.anyDecay = any;
    }

    public int size() {
        return names.length;
    }

    public float clamp(int slot, float v) {
        return slot < 0 || slot >= min.length ? v : Math.max(min[slot], Math.min(max[slot], v));
    }

    static VarTable read(BsonDocument doc, Linker linker, Object2IntOpenHashMap<String> slots)
    {
        List<String> names = new ArrayList<>();
        List<float[]> rows = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (Map.Entry<String, BsonValue> e : doc.entrySet())
        {
            String name = e.getKey();
            BsonValue v = e.getValue();
            if (v.isNull() || name.startsWith("$")) continue;
            if (Builtins.isReserved(name)) linker.error("var '" + name + "' shadows a built-in");
            float[] row = { 0f, -Float.MAX_VALUE, Float.MAX_VALUE, 0f, 0f };
            String label = null;
            if (v.isNumber()) row[0] = (float) v.asNumber().doubleValue();
            else if (v.isDocument())
            {
                BsonDocument d = v.asDocument();
                String[] keys = { "Initial", "Min", "Max", "Decay", "DecayDelay" };
                for (int k = 0; k < keys.length; k++)
                {
                    if (d.isNumber(keys[k])) row[k] = (float) d.getNumber(keys[k]).doubleValue();
                }
                if (d.containsKey("Display"))
                {
                    if (d.isString("Display")) label = d.getString("Display").getValue();
                    else linker.error("var '" + name + "': Display is a label or a translation key");
                }
                for (String k : d.keySet())
                {
                    if (!List.of(keys).contains(k) && !k.equals("Display") && !k.startsWith("$")) linker.error("var '" + name + "': unknown key '" + k + "'");
                }
            }
            else linker.error("var '" + name + "' is a number or { Initial, Min, Max, Decay, DecayDelay, Display }");
            slots.put(name, names.size());
            names.add(name);
            rows.add(row);
            labels.add(label);
        }
        int n = names.size();
        float[] init = new float[n], lo = new float[n], hi = new float[n], decay = new float[n], delay = new float[n];
        for (int i = 0; i < n; i++)
        {
            float[] r = rows.get(i);
            init[i] = r[0];
            lo[i] = r[1];
            hi[i] = r[2];
            decay[i] = Math.max(0f, r[3]);
            delay[i] = Math.max(0f, r[4]);
        }
        return new VarTable(names.toArray(String[]::new), init, lo, hi, decay, delay, labels.toArray(String[]::new));
    }
}
