package me.antir.abilityframework.builtin.ability7.builtin.abilityradial.data;

import com.hypixel.hytale.protocol.InteractionType;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.api.Ability7Api;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.runtime.Bake;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialNode;
import me.antir.abilityframework.builtin.radial.RadialRegistry;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Every learned ability labelled {@value #SUMMON_LABEL} (or under it, {@code Summon.Shikigami}),
 * equipped or not.
 *
 * <pre>{ "OpenRadial": { "Radial": "A7Summons", "Input": "Ability1" } }</pre>
 *
 * <p>A pick takes the loadout slot of the ability the wheel was opened from ({@code Arg}, which
 * {@code OpenRadial} defaults to the casting ability) and presses the pick there. When the opener is
 * not equipped (a command, an item) the pick only presses.
 */
public final class SummonRadial implements RadialRegistry.RadialSource
{
    /** Also the key the saved slice arrangement is filed under. */
    public static final String MENU = "A7Summons";
    public static final String SUMMON_LABEL = "Summon";

    public static void register() {
        RadialRegistry.register(MENU, new SummonRadial());
    }

    private SummonRadial() {}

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
        // The resolved copy carries the labels a modifier added.
        Bake.bake(set);

        InteractionType key = AbilityNodes.key(input);
        List<RadialNode> nodes = new ArrayList<>();
        for (int i = 0; i < set.count(); i++)
        {
            AbilitySet.Instance inst = set.get(i);
            if (inst.resolved == null || !isSummon(inst.resolved.labels)) continue;
            String id = inst.id;
            nodes.add(AbilityNodes.ability(ctx, id, key, c -> swap(c, arg, id, key)).build());
        }
        return nodes;
    }

    private static boolean isSummon(String[] labels)
    {
        for (String label : labels)
        {
            if (label.equals(SUMMON_LABEL) || label.startsWith(SUMMON_LABEL + ".")) return true;
        }
        return false;
    }

    /**
     * Puts the pick where the opener sits in the loadout and presses it. Already equipped in another
     * slot: the two swap places, so the opener's slot does not end up empty.
     */
    private static void swap(RadialContext ctx, String opener, String pick, @Nullable InteractionType key)
    {
        if (!ctx.isValid()) return;
        AbilitySet set = ctx.writer().getComponent(ctx.ref(), Ability7.abilitySetType());
        int slot = set != null && !opener.isEmpty() ? set.loadoutSlotOf(opener) : -1;
        if (slot >= 0 && !opener.equals(pick))
        {
            int was = set.loadoutSlotOf(pick);
            // Refused (not learned, slot out of range): pressing would fire the ability being moved away from.
            if (Ability7Api.equip(ctx.store(), ctx.writer(), ctx.ref(), pick, slot) != slot) return;
            if (was >= 0) Ability7Api.equip(ctx.store(), ctx.writer(), ctx.ref(), opener, was);
        }
        AbilityNodes.press(ctx, pick, key);
    }

    @Override
    @Nonnull
    public String title(@Nonnull RadialContext ctx, @Nonnull String arg) {
        return "Summons";
    }

    @Override
    @Nonnull
    public String emptyMessage() {
        return "You know no summons.";
    }
}
