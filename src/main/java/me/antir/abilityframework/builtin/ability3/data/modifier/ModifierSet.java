package me.antir.abilityframework.builtin.ability3.data.modifier;

import me.antir.abilityframework.builtin.ability3.data.asset.ModifierAsset;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The aggregated deltas of one entity's applicable modifiers for one ability: param
 * multipliers compose multiplicatively, adds additively, cooldown scales multiply.
 * Built once per (abilityId, modifier-set) variant compile.
 */
public final class ModifierSet
{
    private final Map<String, float[]> paramDeltas = new HashMap<>(); // name -> [mult, add]
    private float cooldownScale = 1.0f;

    public static ModifierSet of(List<ModifierAsset> modifiers)
    {
        ModifierSet set = new ModifierSet();
        for (ModifierAsset modifier : modifiers)
        {
            for (ModifierAsset.ModifyEntry entry : modifier.modify())
            {
                if (entry.param != null && !entry.param.isEmpty())
                {
                    float[] delta = set.paramDeltas.computeIfAbsent(entry.param, k -> new float[]{1.0f, 0.0f});
                    delta[0] *= entry.mult;
                    delta[1] += entry.add;
                }
                set.cooldownScale *= entry.cooldownScale;
            }
        }
        return set;
    }

    /** Applies the param's deltas to its baked per-level values (called by the link pass). */
    public void applyToParam(String name, float[] baked)
    {
        float[] delta = paramDeltas.get(name);
        if (delta != null)
        {
            for (int i = 0; i < baked.length; i++)
                baked[i] = baked[i] * delta[0] + delta[1];
        }
    }

    public float cooldownScale() {
        return cooldownScale;
    }
}
