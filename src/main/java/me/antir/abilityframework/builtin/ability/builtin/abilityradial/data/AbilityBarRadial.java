package me.antir.abilityframework.builtin.ability.builtin.abilityradial.data;

import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutBar;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialNode;
import me.antir.abilityframework.builtin.radial.RadialRegistry;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * The caster's active loadout bar as a flat wheel; every slice casts its ability.
 *
 * <pre>{ "Type": "OpenRadial", "Radial": "AbilityBar" }</pre>
 */
public final class AbilityBarRadial implements RadialRegistry.RadialSource
{
    /** Also the key the saved slice arrangement is filed under. */
    public static final String MENU = "AbilityBar";

    public static void register() {
        RadialRegistry.register(MENU, new AbilityBarRadial());
    }

    private AbilityBarRadial() {}

    @Override
    @Nonnull
    public List<RadialNode> nodes(@Nonnull RadialContext ctx, @Nonnull String arg)
    {
        if (!ctx.ref().isValid()) return List.of();
        AbilityLoadoutComponent loadout = ctx.store().getComponent(ctx.ref(), AbilityLoadoutComponent.getComponentType());
        LoadoutBar bar = loadout != null ? loadout.activeBar() : null;
        if (bar == null) return List.of();

        List<RadialNode> nodes = new ArrayList<>(bar.capacity());
        for (int i = 0; i < bar.capacity(); i++)
        {
            AbilityKey key = bar.slot(i);
            if (key.isNone()) continue;
            nodes.add(AbilityNodes.cast(key.name()));
        }
        return nodes;
    }

    @Override
    @Nonnull
    public String title(@Nonnull RadialContext ctx, @Nonnull String arg)
    {
        if (!ctx.ref().isValid()) return "";
        AbilityLoadoutComponent loadout = ctx.store().getComponent(ctx.ref(), AbilityLoadoutComponent.getComponentType());
        LoadoutBar bar = loadout != null ? loadout.activeBar() : null;
        return bar != null ? bar.name() : "";
    }

    @Override
    @Nonnull
    public String emptyMessage() {
        return "Nothing slotted in this bar.";
    }
}
