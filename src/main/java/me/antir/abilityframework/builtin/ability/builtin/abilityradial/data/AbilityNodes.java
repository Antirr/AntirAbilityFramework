package me.antir.abilityframework.builtin.ability.builtin.abilityradial.data;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.CastableViewComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.input.CastQueue;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.cast.CastPress;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownView;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutBar;
import me.antir.abilityframework.builtin.ability.data.loadout.EquipResult;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialNode;
import me.antir.abilityframework.builtin.radial.RadialNodes;
import me.antir.abilityframework.builtin.radial.RadialSlice;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.function.BiConsumer;
import me.antir.abilityframework.builtin.ability.data.registry.DefinitionsRegistry;

/**
 * Builds radial slices for abilities: caption, icon and description from the asset, cooldown sweep
 * and countdown from the cooldown rows, and the blocked wash from the castable cache.
 */
public final class AbilityNodes
{
    private AbilityNodes() {}

    /**
     * A slice for a learned ability. Name, icon and description are read once; level, cooldown and
     * affordability are re-read per frame.
     */
    @Nonnull
    public static RadialNodes.Builder ability(@Nonnull String abilityId, @Nonnull BiConsumer<RadialContext, Boolean> onSelect) {
        return abilityInSlot(abilityId, -1, onSelect);
    }

    /**
     * As {@link #ability}, but affordability is read for the slot, since a slot press passes the full
     * learned gate that a named-ability press skips.
     */
    @Nonnull
    private static RadialNodes.Builder abilityInSlot(@Nonnull String abilityId, int slot,
                                                     @Nonnull BiConsumer<RadialContext, Boolean> onSelect)
    {
        AbilityAsset asset = asset(abilityId);
        return RadialNodes.leaf(abilityId)
            .label(asset != null ? asset.getDisplayName() : abilityId)
            .icon(asset != null ? asset.getIcon() : "")
            .description(asset != null ? asset.getDescription() : "")
            .live((ctx, out) -> resolveAbility(ctx, out, abilityId, slot))
            .onSelect(onSelect);
    }

    /** A slice whose click casts the ability through {@link CastPress}, the keypress funnel. */
    @Nonnull
    public static RadialNode cast(@Nonnull String abilityId)
    {
        return ability(abilityId, (ctx, secondary) -> CastQueue.press(ctx.store(),
            CastPress.ofAbility(ctx.ref(), abilityId, -1, false))).build();
    }

    /**
     * A slice whose click presses a loadout slot, as the key would (with no input, so the unbound
     * move). Unlike {@link #cast} this works for abilities with an empty top-level {@code Execute},
     * such as a stance made of moves.
     *
     * @param abilityId what the tile draws
     */
    @Nonnull
    public static RadialNode tap(@Nonnull String abilityId, int slot)
    {
        return abilityInSlot(abilityId, slot, (ctx, secondary) -> CastQueue.press(ctx.store(),
            CastPress.ofSlot(ctx.ref(), slot, false))).build();
    }

    /**
     * The picker tile: writes the pick into the slot the wheel was opened from, selects it, and
     * presses it as the opening button, so bar, HUD and move page all agree on the pick. The press
     * goes through {@link CastQueue} a tick later, so it resolves against the committed slot write.
     *
     * @param bar   named rather than left to focus, so a bar swap between write and press cannot re-aim it
     * @param input interned through {@link Inputs}; {@link Inputs#NONE} presses the unbound move,
     *              which for a {@code Moves}-built ability is nothing
     */
    @Nonnull
    public static RadialNode swap(@Nonnull String abilityId, @Nonnull String bar, int slot, int input)
    {
        // The ability read, not the slot read: the slot still holds the previous pick while the wheel is up.
        return ability(abilityId, (ctx, secondary) ->
        {
            if (!ctx.isValid()) return;

            AbilityLoadoutComponent loadout = ctx.writer().getComponent(ctx.ref(), AbilityLoadoutComponent.getComponentType());
            if (loadout == null) return;

            // Already on this bar on another key: exchange the two slots, since equipping would be
            // refused as a duplicate and the pick would silently do nothing.
            LoadoutBar target = loadout.bar(bar);
            int already = target != null && !target.allowsDuplicates() ? target.indexOf(abilityId) : -1;
            if (already >= 0 && already != slot && slot >= 0 && slot < target.capacity())
            {
                target.setSlot(already, target.slot(slot));
                target.setSlot(slot, abilityId);
                loadout.markEquippedStale();
            }
            // The API checks learned and bar acceptance. A refusal aborts: pressing the unchanged
            // slot would fire the ability the player was moving away from.
            else if (AbilityApi.equip(ctx.writer(), ctx.ref(), ctx.tick(), bar, slot, abilityId) != EquipResult.OK)
                return;

            // Focus and cursor follow the pick so the mouse buttons address it afterwards; this
            // supersedes any lease the opening hold took out.
            loadout.setActiveBar(bar);
            loadout.select(bar, slot);
            // The readout cannot diff a slot's contents changing under it.
            loadout.markDirty();

            CastQueue.press(ctx.store(), CastPress.ofBarSlot(ctx.ref(), bar, slot, input, false));
        }).build();
    }

    /**
     * One state slice for nesting inside a larger wheel (see {@link StateRadial}); unbuilt so the
     * caller can add its own visibility and close rules.
     *
     * @param labels          optional captions by state name; absent uses the state's {@code Display}
     * @param toggleToDefault re-picking the armed state drops back to the default one
     * @param recast          also cast the ability after arming
     */
    @Nonnull
    public static RadialNodes.Builder state(@Nonnull String abilityId, @Nonnull AbilityStates states,
                                            int index, @Nullable Map<String, String> labels,
                                            boolean toggleToDefault, boolean recast)
    {
        return StateRadial.node(abilityId, states, index, labels, toggleToDefault, recast);
    }

    /**
     * Per-frame: level on the caption (the badge belongs to the cooldown), cooldown, affordability.
     *
     * @param slot the loadout slot a click presses, or -1 when the click names the ability
     */
    private static void resolveAbility(RadialContext ctx, RadialSlice.Builder out, String abilityId, int slot)
    {
        if (!ctx.isValid()) return;

        AbilityStorageComponent storage = ctx.store().getComponent(ctx.ref(), AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(abilityId) : null;
        if (row == null) return;

        if (row.level() > 1)
        {
            AbilityAsset asset = asset(abilityId);
            out.label((asset != null ? asset.getDisplayName() : abilityId) + " (" + row.level() + ")");
        }

        CooldownView cooldown = CooldownView.of(ctx.store(), ctx.ref(), abilityId, ctx.tick(), ctx.tps());
        out.cooldown(cooldown.remainingFraction(), badge(cooldown, ctx.tps()));

        affordability(ctx, out, abilityId, slot);
    }

    /**
     * Draws the blocked wash when the gate would refuse this slice.
     *
     * <ul>
     * <li>Read from {@link CastableViewComponent} ({@code CastableSystems.Sweep} fills it): a probe
     *     needs a {@code CommandBuffer}, which a wheel refresh does not have.</li>
     * <li>UNKNOWN leaves the flag alone, avoiding a one-frame flicker before the sweep answers.</li>
     * <li>A cooldown does not darken the slice; its sweep and countdown already say so.</li>
     * </ul>
     */
    private static void affordability(RadialContext ctx, RadialSlice.Builder out, String abilityId, int slot)
    {
        if (!ctx.isValid()) return;

        CastableViewComponent view = ctx.store().getComponent(ctx.ref(), CastableViewComponent.getComponentType());
        if (view == null) return;

        int state = slot >= 0 ? view.slotState(slot) : view.abilityState(abilityId, ctx.tick());
        if (state == CastableViewComponent.UNKNOWN) return;

        out.affordable(state == CastableViewComponent.READY);
    }

    /**
     * "2.4" while the cooldown is blocking, empty otherwise (so a charge pool with charges left shows
     * no badge).
     */
    @Nonnull
    public static String badge(@Nonnull CooldownView view, int tps)
    {
        if (!view.isBlocking()) return "";
        return String.format("%.1f", view.remainingSeconds(tps));
    }

    @Nullable
    public static AbilityAsset asset(@Nonnull String abilityId)
    {
        return DefinitionsRegistry.ABILITIES.definitionOf(abilityId);
    }

    /**
     * A throwaway probing cast context for evaluating an ability's authored expressions (unlock
     * gates, guards) from a wheel, using the runtime's own context builder.
     *
     * <ul>
     * <li>{@code probing} is set, so nothing spends, applies or announces.</li>
     * <li>Name the move the expression was compiled in ({@code ""} is the top-level
     *     {@code Execute}): {@code Stage.CAST} scratch slots are numbered per program, so the wrong
     *     move silently reads other values.</li>
     * <li>Null when nothing defines the ability. An unlearned caster (e.g. an item wielder) gets
     *     level {@value LearnedAbility#DEFAULT_LEVEL}.</li>
     * </ul>
     */
    @Nullable
    public static AbilityContext context(@Nonnull RadialContext ctx, @Nonnull String abilityId,
                                         @Nonnull String moveName)
    {
        // The viewer's own copy, including mods applied to them.
        ProgramRegistry.Compiled compiled = AbilityPrograms.of(ctx.store(), ctx.ref(), abilityId);
        if (compiled == null) return null;

        int move = moveName.isEmpty() ? 0 : compiled.indexOf(moveName);
        Program program = compiled.move(move < 0 ? 0 : move);
        if (program == null) program = Program.EMPTY;

        AbilityStorageComponent storage = ctx.isValid()
            ? ctx.store().getComponent(ctx.ref(), AbilityStorageComponent.getComponentType()) : null;
        LearnedAbility row = storage != null ? storage.getRow(abilityId) : null;

        AbilityContext out = AbilitySystems.contextOn(ctx.store(), ctx.ref(), program,
            row != null ? row.level() : LearnedAbility.DEFAULT_LEVEL, ctx.tick(), ctx.tps());
        out.probing = true;
        return out;
    }
}
