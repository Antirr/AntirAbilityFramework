package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;

import java.util.Arrays;

/**
 * Flag variant source (design 6.1 extension): {@code "Flag:<Name>"} sets its bit while the
 * caster's {@link AbilityData} carries that boolean flag — the same {@code isActive} read
 * the {@code HasFlag} guard uses (flag set, or number &ge; 1). Inherently parameterised
 * (which flag), so it has no plain form: every name binds one flag to one bit at intern time.
 */
public final class FlagVariantProvider implements VariantProvider
{
    private static final String PREFIX = "Flag:";

    private int ownedBits;
    private int[] bits = new int[0];
    private int[] flags = new int[0];

    @Override
    public boolean owns(String name) {
        return name.startsWith(PREFIX);
    }

    @Override
    public void bind(String name, int bit)
    {
        ownedBits |= bit;
        int n = bits.length;
        bits = Arrays.copyOf(bits, n + 1);
        flags = Arrays.copyOf(flags, n + 1);
        bits[n] = bit;
        flags[n] = DataKeys.intern(name.substring(PREFIX.length()));
    }

    @Override
    public int compute(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, int neededMask)
    {
        if ((neededMask & ownedBits) == 0) return 0;
        AbilityData store = accessor.getComponent(entity, AbilityData.getComponentType());
        if (store == null) return 0;
        int mask = 0;
        for (int i = 0; i < bits.length; i++)
            if (store.isActive(flags[i])) mask |= bits[i];
        return mask;
    }
}
