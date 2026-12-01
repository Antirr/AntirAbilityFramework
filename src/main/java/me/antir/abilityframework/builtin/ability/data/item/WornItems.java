package me.antir.abilityframework.builtin.ability.data.item;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The registry of worn-item containers: the engine's armour plus any container a host registers at
 * setup (the engine's four armour slots cannot be widened).
 *
 * <pre>{@code
 * // In the host module's setup():
 * WornItems.register("arcane:equipment", (access, ref, out) -> {
 *     EquipmentComponent worn = access.getComponent(ref, EquipmentComponent.getComponentType());
 *     if (worn == null) return;
 *     for (ArcaneEquipSlot slot : ArcaneEquipSlot.VALUES) out.accept(worn.get(slot));
 * });
 * }</pre>
 *
 * <p>Sources are walked in registration order and callers diff position by position against last
 * tick, so a source must yield a stable number of slots in a stable order: {@code out.accept(null)}
 * for an empty slot, never a skip.
 */
public final class WornItems
{
    private WornItems() {}

    /** Must yield every slot in a fixed order, empty ones as {@code null}. */
    @FunctionalInterface
    public interface Source
    {
        void forEachWorn(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, Consumer<ItemStack> out);
    }

    private record Entry(String id, Source source) {}

    /** Copy-on-write, so a sweep in progress finishes against the list it started with. */
    private static volatile Entry[] sources = new Entry[0];

    // ======================== REGISTRATION ========================
    /** Registers a worn container, replacing any source of the same id. Call at module setup. */
    public static synchronized void register(String id, Source source)
    {
        if (id == null || id.isEmpty() || source == null) return;

        List<Entry> next = new ArrayList<>(sources.length + 1);
        for (Entry entry : sources)
        {
            if (!entry.id().equals(id)) next.add(entry);
        }
        next.add(new Entry(id, source));
        sources = next.toArray(new Entry[0]);
    }

    /** In walk order. */
    public static List<String> registered()
    {
        Entry[] snapshot = sources;
        List<String> ids = new ArrayList<>(snapshot.length);
        for (Entry entry : snapshot) ids.add(entry.id());
        return ids;
    }

    // ======================== THE WALK ========================
    /** One source's slots; an unregistered id yields nothing. */
    public static void forEach(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                               String sourceId, Consumer<ItemStack> out)
    {
        if (ref == null || !ref.isValid() || sourceId == null) return;

        for (Entry entry : sources)
        {
            if (sourceId.equals(entry.id())) entry.source().forEachWorn(access, ref, out);
        }
    }

    // ======================== THE ENGINE'S OWN ========================
    /**
     * Registers the engine's armour first in walk order (called by {@code AbilityModule}). The
     * component type is resolved inside the lambda: it is not available during plugin setup.
     */
    public static void registerArmor()
    {
        register(ItemPlaces.ENGINE_ARMOR, (access, ref, out) ->
        {
            InventoryComponent.Armor armor = access.getComponent(ref, InventoryComponent.Armor.getComponentType());
            ItemContainer container = armor != null ? armor.getInventory() : null;
            if (container == null)
            {
                // Yield the default width so later sources' positions do not shift.
                for (int slot = 0; slot < InventoryComponent.DEFAULT_ARMOR_CAPACITY; slot++) out.accept(null);
                return;
            }

            short capacity = container.getCapacity();
            for (short slot = 0; slot < capacity; slot++) out.accept(container.getItemStack(slot));
        });
    }
}
