package me.antir.abilityframework.builtin.ability3.core.slots;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.data.LoadoutBar;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * The framework seam for held-item ability loadouts: a content plugin {@link #register registers} its
 * concrete {@link SlotGroup groups} (which bars exist, which held items show them, how they land) and the
 * generic slot systems — {@link SlotHeldSystem} and {@link SlotCycleInteraction} — consult this registry
 * instead of any hardcoded layout. The framework itself ships no bar names, item ids or group knowledge;
 * with nothing registered the systems simply no-op.
 *
 * <p>All registered bars install onto the ONE shared {@link AbilityLoadout} component ADDITIVELY and in
 * registration order (see {@link #install}). That order is the positional key the persisted slot array is
 * indexed by, so content must register its groups in a stable order across versions.
 */
public final class SlotLayoutRegistry
{
    private static final List<SlotGroup> GROUPS = new ArrayList<>();

    private SlotLayoutRegistry() {}

    /** Registers (or reconciles by id, for hot-reload) a group. Registration order is the install order. */
    public static synchronized void register(SlotGroup group)
    {
        if (group == null) return;
        for (int i = 0; i < GROUPS.size(); i++)
        {
            if (GROUPS.get(i).id().equals(group.id()))
            {
                GROUPS.set(i, group);
                return;
            }
        }
        GROUPS.add(group);
    }

    /** The group a held item shows, resolved by its asset id, or null when it is not a slot item. */
    @Nullable
    public static String groupForItem(@Nullable ItemStack held)
    {
        if (ItemStack.isEmpty(held)) return null;
        String id = held.getItemId();
        for (SlotGroup g : GROUPS)
            if (g.showsItem(id)) return g.id();
        return null;
    }

    /** The registered group with this id, or null. */
    @Nullable
    public static SlotGroup group(@Nullable String id)
    {
        if (id == null) return null;
        for (SlotGroup g : GROUPS)
            if (g.id().equals(id)) return g;
        return null;
    }

    /**
     * Installs every registered group's bars ADDITIVELY (via {@link AbilityLoadout#addLayout}) in
     * registration order: missing bars are appended, a rejoin's decoded placeholders reconcile to these real
     * definitions, and bars other plugins share on the component are never touched. Idempotent.
     */
    public static void install(@Nullable AbilityLoadout loadout)
    {
        if (loadout == null || GROUPS.isEmpty()) return;
        List<LoadoutBar> bars = new ArrayList<>();
        for (SlotGroup g : GROUPS)
            g.appendBars(bars);
        loadout.addLayout(bars.toArray(new LoadoutBar[0]));
    }

    /** The group a bar belongs to, or null if no registered group owns it. */
    @Nullable
    public static String groupOfBar(@Nullable String barName)
    {
        if (barName == null) return null;
        for (SlotGroup g : GROUPS)
            if (g.hasBar(barName)) return g.id();
        return null;
    }

    /** Whether a bar index currently belongs to the named group. */
    public static boolean isInGroup(AbilityLoadout loadout, int barIndex, @Nullable String groupId)
    {
        if (barIndex < 0 || groupId == null) return false;
        return groupId.equals(groupOfBar(loadout.bar(barIndex).name()));
    }

    /** The present bar indices of a group in cycle order, or an empty array. */
    public static int[] barsInGroup(AbilityLoadout loadout, @Nullable String groupId)
    {
        SlotGroup g = group(groupId);
        if (g == null) return new int[0];
        String[] names = g.barNames();
        int[] scratch = new int[names.length];
        int n = 0;
        for (String name : names)
        {
            int idx = loadout.barIndexByName(name);
            if (idx >= 0) scratch[n++] = idx;
        }
        int[] result = new int[n];
        System.arraycopy(scratch, 0, result, 0, n);
        return result;
    }

    /** The index of the first present bar of a group (the default landing bar), or -1. */
    public static int firstBarOfGroup(AbilityLoadout loadout, @Nullable String groupId)
    {
        int[] bars = barsInGroup(loadout, groupId);
        return bars.length > 0 ? bars[0] : -1;
    }

    /**
     * A one-line feedback summary of a bar's slots, e.g. {@code "Active1  1:strike 2:bolt 3:dash U:guard"}.
     * Empty slots show a dash; a four-slot bar labels its last slot {@code U} (the Use button of a slot item).
     */
    public static String describe(AbilityLoadout loadout, ComponentAccessor<EntityStore> access,
                                  Ref<EntityStore> ref, String barName)
    {
        int idx = loadout.barIndexByName(barName);
        int slots = idx >= 0 ? loadout.bar(idx).capacity() : 0;
        StringBuilder sb = new StringBuilder(barName);
        for (int i = 0; i < slots; i++)
        {
            String id = loadout.abilityIdAtSlot(access, ref, barName, i);
            String label = (id == null || id.isEmpty()) ? "-" : id;
            boolean isUse = slots == 4 && i == slots - 1;
            sb.append("  ").append(isUse ? "U:" : (i + 1) + ":").append(label);
        }
        return sb.toString();
    }
}
