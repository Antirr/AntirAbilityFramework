package me.antir.abilityframework.builtin.radial.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.radial.RadialModule;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/**
 * Per-player slice ordering for the radial wheels: which entry sits at north, which at north-east,
 * and so on, remembered per menu across sessions.
 *
 * <p>Ordering is a PLAYER preference, not a server one — two people with the same abilities want
 * them under different fingers — so it rides the player's own entity rather than a config file.
 * That also means it persists, migrates and backs up with everything else the player owns, and
 * needs no filesystem access from a server plugin.
 *
 * <p>Stored as two parallel string arrays: {@code menuIds[i]} names a wheel and {@code orders[i]}
 * is its comma-joined list of {@code RadialNode.orderKey()}s. Keys are whatever the menu's author
 * chose — ability ids, state names, option keys — none of which may contain a comma;
 * {@link #encode} drops any that do rather than corrupting the row.
 *
 * <p>A saved order is a PREFERENCE, never a filter. {@link #apply} moves known keys to the front in
 * the saved sequence and appends everything else in its natural order, so an entry that appeared
 * after the arrangement was saved still shows up — at the end, where the player can then move it.
 */
public class RadialLayout implements Component<EntityStore>
{
    private static final String[] NO_STRINGS = new String[0];
    private static final char SEPARATOR = ',';

    public static final BuilderCodec<RadialLayout> CODEC = BuilderCodec.builder(RadialLayout.class, RadialLayout::new)
        .append(new KeyedCodec<>("MenuIds", Codec.STRING_ARRAY), (c, v) -> c.menuIds = v != null ? v : NO_STRINGS, c -> c.menuIds)
        .documentation("Radial menu identifiers; parallel to Orders.").add()
        .append(new KeyedCodec<>("Orders", Codec.STRING_ARRAY), (c, v) -> c.orders = v != null ? v : NO_STRINGS, c -> c.orders)
        .documentation("Comma-joined slice order keys, one row per menu id.").add()
        .afterDecode(RadialLayout::normalize)
        .build();

    private String[] menuIds = NO_STRINGS;
    private String[] orders = NO_STRINGS;

    public static ComponentType<EntityStore, RadialLayout> getComponentType() {
        return RadialModule.layoutType();
    }

    /** A short row count mismatch would index out of bounds on every later read; truncate once here. */
    private void normalize()
    {
        int count = Math.min(menuIds.length, orders.length);
        if (menuIds.length != count) menuIds = Arrays.copyOf(menuIds, count);
        if (orders.length != count) orders = Arrays.copyOf(orders, count);
    }

    // ======================== READ ========================
    /** The saved order for a menu, or an empty list when the player has never arranged it. */
    @Nonnull
    public List<String> order(@Nonnull String menuId)
    {
        int row = rowOf(menuId);
        if (row < 0) return List.of();
        return decode(orders[row]);
    }

    /**
     * Reorders {@code items} to match the saved arrangement: saved keys first in their saved
     * sequence, then everything unsaved in the order it arrived. Returns {@code items} untouched
     * when nothing is saved, which is the common path.
     */
    @Nonnull
    public <T> List<T> apply(@Nonnull String menuId, @Nonnull List<T> items, @Nonnull Function<T, String> keyOf)
    {
        List<String> saved = order(menuId);
        if (saved.isEmpty() || items.size() < 2) return items;

        List<T> remaining = new ArrayList<>(items);
        List<T> out = new ArrayList<>(items.size());
        for (String key : saved)
        {
            for (int i = 0; i < remaining.size(); i++)
            {
                if (key.equals(keyOf.apply(remaining.get(i))))
                {
                    out.add(remaining.remove(i));
                    break;
                }
            }
        }
        out.addAll(remaining);
        return out;
    }

    // ======================== WRITE ========================
    /** Saves an arrangement. An empty or null list clears the menu back to natural order. */
    public void setOrder(@Nonnull String menuId, @Nullable List<String> keys)
    {
        if (keys == null || keys.isEmpty())
        {
            clear(menuId);
            return;
        }

        String encoded = encode(keys);
        int row = rowOf(menuId);
        if (row >= 0)
        {
            orders[row] = encoded;
            return;
        }

        menuIds = Arrays.copyOf(menuIds, menuIds.length + 1);
        orders = Arrays.copyOf(orders, orders.length + 1);
        menuIds[menuIds.length - 1] = menuId;
        orders[orders.length - 1] = encoded;
    }

    /** Forgets a menu's arrangement, dropping the row entirely so it costs nothing on disk. */
    public boolean clear(@Nonnull String menuId)
    {
        int row = rowOf(menuId);
        if (row < 0) return false;

        String[] nextIds = new String[menuIds.length - 1];
        String[] nextOrders = new String[orders.length - 1];
        System.arraycopy(menuIds, 0, nextIds, 0, row);
        System.arraycopy(menuIds, row + 1, nextIds, row, menuIds.length - row - 1);
        System.arraycopy(orders, 0, nextOrders, 0, row);
        System.arraycopy(orders, row + 1, nextOrders, row, orders.length - row - 1);
        menuIds = nextIds;
        orders = nextOrders;
        return true;
    }

    /**
     * Moves one key to a new position within a menu's arrangement, seeding the arrangement from
     * {@code currentKeys} when the player has never saved one. This is what a drag or a "move
     * left/right" binding calls; it does not need to know whether an order already exists.
     */
    public void move(@Nonnull String menuId, @Nonnull List<String> currentKeys, @Nonnull String key, int toIndex)
    {
        List<String> working = new ArrayList<>(order(menuId));
        // Seed from what is on screen, then fold in anything saved but not currently shown, so
        // rearranging a paged wheel cannot silently drop the keys sitting on the other page.
        for (String candidate : currentKeys)
            if (!working.contains(candidate)) working.add(candidate);

        working.remove(key);
        int clamped = Math.max(0, Math.min(toIndex, working.size()));
        working.add(clamped, key);
        setOrder(menuId, working);
    }

    // ======================== ENCODING ========================
    private int rowOf(String menuId)
    {
        for (int i = 0; i < menuIds.length; i++)
            if (menuId.equals(menuIds[i])) return i;
        return -1;
    }

    /** Keys containing the separator are skipped: a truncated row is worse than a missing key. */
    private static String encode(List<String> keys)
    {
        StringBuilder out = new StringBuilder();
        for (String key : keys)
        {
            if (key == null || key.isEmpty() || key.indexOf(SEPARATOR) >= 0) continue;
            if (out.length() > 0) out.append(SEPARATOR);
            out.append(key);
        }
        return out.toString();
    }

    private static List<String> decode(String encoded)
    {
        if (encoded == null || encoded.isEmpty()) return List.of();
        List<String> out = new ArrayList<>();
        int start = 0;
        while (true)
        {
            int next = encoded.indexOf(SEPARATOR, start);
            String part = next < 0 ? encoded.substring(start) : encoded.substring(start, next);
            if (!part.isEmpty()) out.add(part);
            if (next < 0) break;
            start = next + 1;
        }
        return out;
    }

    @Override
    public Component<EntityStore> clone()
    {
        RadialLayout copy = new RadialLayout();
        copy.menuIds = menuIds.clone();
        copy.orders = orders.clone();
        return copy;
    }
}
