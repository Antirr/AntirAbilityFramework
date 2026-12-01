package me.antir.abilityframework.builtin.ability7.builtin.abilityradial.data;

import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialNode;
import me.antir.abilityframework.builtin.radial.RadialRegistry;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * The caster's loadout as a flat wheel; every slice presses its ability (the move on the opener's
 * {@code Input} key, else {@link AbilityNodes#pick}'s default).
 *
 * <pre>{ "OpenRadial": "A7Loadout" }
 * { "OpenRadial": { "Radial": "A7Loadout", "Input": "Ability1" } }</pre>
 */
public final class LoadoutRadial implements RadialRegistry.RadialSource
{
    /** Also the key the saved slice arrangement is filed under. Prefixed: gen-4's wheels share the registry. */
    public static final String MENU = "A7Loadout";

    public static void register() {
        RadialRegistry.register(MENU, new LoadoutRadial());
    }

    private LoadoutRadial() {}

    @Override
    @Nonnull
    public List<RadialNode> nodes(@Nonnull RadialContext ctx, @Nonnull String arg) {
        return nodes(ctx, arg, "");
    }

    @Override
    @Nonnull
    public List<RadialNode> nodes(@Nonnull RadialContext ctx, @Nonnull String arg, @Nonnull String input)
    {
        if (!ctx.isValid()) return List.of();
        AbilitySet set = ctx.store().getComponent(ctx.ref(), Ability7.abilitySetType());
        if (set == null) return List.of();

        String[] loadout = set.loadout(Ability7.config().loadoutTotal());
        List<RadialNode> nodes = new ArrayList<>(loadout.length);
        for (String id : loadout)
        {
            if (id == null || id.isEmpty()) continue;
            // The active bar only: an ability on a bar that is put away binds no key, so it has no slice either.
            int slot = set.slotOf(id);
            if (slot < 0 || !set.get(slot).equipped) continue;
            nodes.add(AbilityNodes.cast(ctx, id, AbilityNodes.key(input)));
        }
        return nodes;
    }

    @Override
    @Nonnull
    public String title(@Nonnull RadialContext ctx, @Nonnull String arg) {
        return "Loadout";
    }

    @Override
    @Nonnull
    public String emptyMessage() {
        return "Nothing equipped.";
    }
}
