package me.antir.abilityframework.builtin.ability7.builtin.abilityradial.data;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.compile.ModeTable;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.op.ModeOps;
import me.antir.abilityframework.builtin.ability7.runtime.Bake;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.ModeDisplay;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialNode;
import me.antir.abilityframework.builtin.radial.RadialNodes;
import me.antir.abilityframework.builtin.radial.ui.RadialPage;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * An ability's {@code Modes} as wheels: the mode wheel (one slice per mode, a pick chooses it, its
 * toggles fan out of it on hover) and the toggle wheel (one mode's toggles, flat). Everything comes
 * from the caster's resolved {@link ModeTable}, so a mode or toggle a modifier adds gets a slice, and
 * picks go through {@link ModeOps#choose}/{@link ModeOps#toggle}, the same writes the ops make.
 *
 * <ul>
 * <li>A mode or toggle whose {@code Requires} is false is hidden (locked); one whose {@code Open} is
 *     false is washed but pickable, as the {@code Mode} op allows: the fallback stands in until it opens.</li>
 * <li>Captions: the caller's {@code Labels} entry by name, else the authored {@code Name}.</li>
 * </ul>
 */
public final class ModeRadial
{
    /** Saved arrangements are per ability. */
    public static final String MODES_PREFIX = "a7:modes:";
    public static final String TOGGLES_PREFIX = "a7:toggles:";

    private static final String OFF_LABEL_COLOR = "#8d99adff";

    private ModeRadial() {}

    // ======================== OPENING ========================
    /**
     * @param toggles   fan each mode's toggles out of its slice
     * @param announce  a pick is notified, as the {@code Mode} op does by default
     * @return false when the entity is not a player, has not learned the ability, it has no modes, or
     *         every slice is locked
     */
    public static boolean openModes(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref, @Nonnull String abilityId,
                                    @Nullable String title, @Nullable Map<String, String> labels, boolean toggles, boolean announce)
    {
        RadialContext ctx = new RadialContext(ref, store);
        List<RadialNode> nodes = modeNodes(ctx, abilityId, labels, toggles, announce);
        if (nodes.isEmpty()) return false;
        // A mode wheel is explored by moving the cursor: hover is the only way to its toggles.
        return RadialPage.open(store, ref, MODES_PREFIX + abilityId, title(ctx, abilityId, title), nodes, null, toggles);
    }

    /**
     * @param mode the mode whose toggles to show; null or unknown = the mode in force when it opens
     */
    public static boolean openToggles(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref, @Nonnull String abilityId,
                                      @Nullable String mode, @Nullable String title, @Nullable Map<String, String> labels)
    {
        RadialContext ctx = new RadialContext(ref, store);
        List<RadialNode> nodes = toggleNodes(ctx, abilityId, mode, labels);
        if (nodes.isEmpty()) return false;
        return RadialPage.open(store, ref, TOGGLES_PREFIX + abilityId, title(ctx, abilityId, title), nodes, null);
    }

    // ======================== EMBEDDING ========================
    /**
     * The mode wheel's slices, for a wheel that shows an ability's modes inside a ring of its own.
     * Picks behave as on the mode wheel: a mode is chosen and the wheel closes.
     *
     * @param toggles fan each mode's toggles out of its slice, reached by HOVER only (a click chooses)
     * @return empty when the caster has not learned the ability or it has no modes
     */
    @Nonnull
    public static List<RadialNode> modeNodes(@Nonnull RadialContext ctx, @Nonnull String abilityId, @Nullable Map<String, String> labels,
                                             boolean toggles, boolean announce)
    {
        ModeTable table = table(ctx, abilityId);
        if (table == null) return List.of();
        List<RadialNode> nodes = new ArrayList<>(table.names.length);
        for (int i = 0; i < table.names.length; i++) nodes.add(mode(ctx, abilityId, table, i, labels, toggles, announce));
        return nodes;
    }

    /**
     * The toggle wheel's slices: one mode's toggles, flat, each hiding itself while locked. A pick
     * flips it and keeps the wheel up.
     *
     * @param mode the mode whose toggles to list; null or unknown = the mode in force now
     * @return empty when the ability has no modes or that mode has no toggles
     */
    @Nonnull
    public static List<RadialNode> toggleNodes(@Nonnull RadialContext ctx, @Nonnull String abilityId, @Nullable String mode,
                                               @Nullable Map<String, String> labels)
    {
        ModeTable table = table(ctx, abilityId);
        if (table == null) return List.of();
        int of = mode != null ? table.modeIndex(mode) : -1;
        if (of < 0) of = inForce(ctx, abilityId, table);
        List<RadialNode> nodes = new ArrayList<>();
        for (int t = 0; t < table.toggleNames.length; t++)
        {
            if (table.toggleMode[t] == of) nodes.add(toggle(ctx, abilityId, table, t, labels, true));
        }
        return nodes;
    }

    // ======================== SLICES ========================
    /**
     * One mode. Its toggles are its children, filtered by {@code Requires} once per wheel session: the
     * wheel hides a branch whose children are all hidden, and a mode must not vanish because its
     * toggles are locked.
     */
    private static RadialNode mode(RadialContext ctx, String abilityId, ModeTable table, int i,
                                   @Nullable Map<String, String> labels, boolean toggles, boolean announce)
    {
        String closed = AbilityNodes.text(ctx, ModeDisplay.CLOSED, "Closed");
        String standingIn = AbilityNodes.text(ctx, ModeDisplay.STANDING_IN, "Standing in");
        RadialNodes.Builder node = RadialNodes.leaf(table.names[i])
            .label(label(ctx, labels, table.names[i], table.display[i]))
            .description(AbilityNodes.text(ctx, table.detail[i], ""))
            .icon(table.icon[i] != null ? table.icon[i] : "")
            .live((c, out) -> live(c, abilityId, table, (set, slot, frame) ->
            {
                int chosen = table.chosen(set.get(slot).vars);
                boolean inForce = table.inForce[i].test(frame);
                out.active(chosen == i);
                out.visible(passes(table.requires(i), frame));
                out.affordable(table.usable[i].test(frame));
                out.cost(chosen == i && !inForce ? closed : chosen != i && inForce ? standingIn : "");
            }))
            .onSelect(c -> live(c, abilityId, table, (set, slot, frame) ->
            {
                if (passes(table.requires(i), frame)) ModeOps.choose(frame, table, i, announce, false);
            }))
            .expandOnClick(false)
            .closeOnSelect(true);
        if (toggles) node.children(c -> unlockedToggles(c, abilityId, table, i, labels));
        return node.build();
    }

    private static List<RadialNode> unlockedToggles(RadialContext ctx, String abilityId, ModeTable table, int mode,
                                                    @Nullable Map<String, String> labels)
    {
        List<RadialNode> out = new ArrayList<>();
        live(ctx, abilityId, table, (set, slot, frame) ->
        {
            for (int t = 0; t < table.toggleNames.length; t++)
            {
                if (table.toggleMode[t] == mode && passes(table.toggleRequires[t], frame)) out.add(toggle(ctx, abilityId, table, t, labels, false));
            }
        });
        return out;
    }

    /**
     * One toggle; a pick flips it and keeps the wheel up.
     *
     * @param hideLocked re-test {@code Requires} per frame (the flat wheel; a fanned toggle was filtered already)
     */
    private static RadialNode toggle(RadialContext ctx, String abilityId, ModeTable table, int t,
                                     @Nullable Map<String, String> labels, boolean hideLocked)
    {
        String on = AbilityNodes.text(ctx, ModeDisplay.ON, "On");
        String off = AbilityNodes.text(ctx, ModeDisplay.OFF, "Off");
        return RadialNodes.leaf(table.toggleNames[t])
            .label(label(ctx, labels, table.toggleNames[t], table.toggleDisplay[t]))
            .description(AbilityNodes.text(ctx, table.toggleDetail[t], ""))
            .icon(table.toggleIcon[t] != null ? table.toggleIcon[t] : "")
            .live((c, out) -> live(c, abilityId, table, (set, slot, frame) ->
            {
                boolean lit = table.lit(set.get(slot).vars, t);
                out.active(lit);
                out.cost(lit ? on : off);
                out.labelColor(lit ? "" : OFF_LABEL_COLOR);
                out.affordable(table.toggleUsable[t].test(frame));
                if (hideLocked) out.visible(passes(table.toggleRequires[t], frame));
            }))
            .onSelect(c -> live(c, abilityId, table, (set, slot, frame) -> ModeOps.toggle(frame, table, t, null, false, false)))
            .closeOnSelect(false)
            .build();
    }

    // ======================== READS ========================
    @FunctionalInterface
    private interface InstanceWork
    {
        void run(AbilitySet set, int slot, EffectContext frame);
    }

    /**
     * Runs {@code work} in a frame on the caster's instance of the ability, when it is still learned
     * and resolved to the same table (a reload or a structural modifier swaps the table; the stale
     * wheel then does nothing until reopened).
     */
    private static void live(RadialContext ctx, String abilityId, ModeTable table, InstanceWork work)
    {
        if (!ctx.isValid()) return;
        AbilitySet set = ctx.writer().getComponent(ctx.ref(), Ability7.abilitySetType());
        int slot = set != null ? set.slotOf(abilityId) : -1;
        if (slot < 0 || !set.get(slot).isReady() || set.get(slot).resolved.modes != table) return;
        AbilityNodes.inFrame(ctx, set, slot, frame -> work.run(set, slot, frame));
    }

    @Nullable
    private static ModeTable table(RadialContext ctx, String abilityId)
    {
        if (!ctx.isValid()) return null;
        AbilitySet set = ctx.store().getComponent(ctx.ref(), Ability7.abilitySetType());
        if (set == null) return null;
        Bake.bake(set);
        int slot = set.slotOf(abilityId);
        // The caster's resolved copy, so a mode a modifier patched in gets a slice.
        return slot >= 0 && set.get(slot).isReady() ? set.get(slot).resolved.modes : null;
    }

    private static int inForce(RadialContext ctx, String abilityId, ModeTable table)
    {
        int[] found = { 0 };
        live(ctx, abilityId, table, (set, slot, frame) ->
        {
            for (int i = 0; i < table.inForce.length; i++)
            {
                if (table.inForce[i].test(frame))
                {
                    found[0] = i;
                    return;
                }
            }
        });
        return found[0];
    }

    private static boolean passes(@Nullable Expr gate, EffectContext frame) {
        return gate == null || gate.test(frame);
    }

    private static String label(RadialContext ctx, @Nullable Map<String, String> labels, String name, String display)
    {
        String override = labels != null ? labels.get(name) : null;
        return AbilityNodes.text(ctx, override != null && !override.isEmpty() ? override : display, RadialNodes.prettify(name));
    }

    private static String title(RadialContext ctx, String abilityId, @Nullable String title)
    {
        if (title != null && !title.isEmpty()) return AbilityNodes.text(ctx, title, title);
        A7AbilityAsset asset = A7AbilityAsset.getAssetMap().getAsset(abilityId);
        return asset != null ? AbilityNodes.text(ctx, asset.nameKey(), abilityId) : abilityId;
    }
}
