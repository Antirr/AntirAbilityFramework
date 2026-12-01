package me.antir.abilityframework.builtin.ability.builtin.abilityradial.data.radial;

import me.antir.abilityframework.builtin.ability.builtin.abilityradial.data.AbilityNodes;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialNode;
import me.antir.abilityframework.builtin.radial.RadialRegistry;
import me.antir.abilityframework.data.Tags;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Every enabled learned ability tagged {@value #SUMMON_TAG}, whatever is slotted.
 *
 * <pre>{ "Type": "OpenRadial", "Radial": "Summons", "Input": "Primary" }</pre>
 *
 * <p>A pick is a {@link AbilityNodes#swap}: it re-points the bar slot the wheel was opened from and
 * presses it. When the opener is in no bar (command, item, script) a pick casts instead.
 */
public final class SummonRadial implements RadialRegistry.RadialSource
{
    /** Also the key the saved slice arrangement is filed under. */
    public static final String MENU = "Summons";
    public static final String SUMMON_TAG = "Summon";

    public static void register()
    {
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
        if (!ctx.ref().isValid()) return List.of();
        AbilityStorageComponent storage = ctx.store().getComponent(ctx.ref(), AbilityStorageComponent.getComponentType());
        if (storage == null) return List.of();

        int summonTag = Tags.indexOf(SUMMON_TAG);
        if (summonTag < 0) return List.of();

        Slot target = slotOf(ctx, arg);
        // indexOf, not intern: an undeclared spelling means no button, not a new interned id.
        int button = Inputs.indexOf(input);

        List<RadialNode> nodes = new ArrayList<>();
        for (LearnedAbility row : storage.getRows())
        {
            if (!row.isEnabled()) continue;

            // The owner's compiled copy, since a mod may add the tag.
            ProgramRegistry.Compiled compiled = AbilityPrograms.of(ctx.store(), ctx.ref(), row.key());
            if (compiled == null || !compiled.hasTag(summonTag)) continue;

            nodes.add(target == null ? AbilityNodes.cast(row.id())
                : AbilityNodes.swap(row.id(), target.bar, target.slot, button));
        }
        return nodes;
    }

    /**
     * The bar slot holding the opening ability ({@code arg}, which {@code OpenRadial} defaults to the
     * casting ability), preferring the focused bar; null when it is in none.
     */
    @Nullable
    private static Slot slotOf(@Nonnull RadialContext ctx, @Nonnull String abilityId)
    {
        if (abilityId.isEmpty()) return null;

        AbilityLoadoutComponent loadout = ctx.store().getComponent(ctx.ref(), AbilityLoadoutComponent.getComponentType());
        if (loadout == null) return null;

        Slot first = null;
        String focused = loadout.activeBarName();
        for (String where : loadout.whereEquipped(abilityId))
        {
            int split = where.lastIndexOf('/');
            if (split <= 0) continue;

            String bar = where.substring(0, split);
            int slot;
            try
            {
                slot = Integer.parseInt(where.substring(split + 1));
            }
            catch (NumberFormatException ignored)
            {
                continue;
            }

            if (bar.equalsIgnoreCase(focused)) return new Slot(bar, slot);
            if (first == null) first = new Slot(bar, slot);
        }
        return first;
    }

    private record Slot(String bar, int slot) {}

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
