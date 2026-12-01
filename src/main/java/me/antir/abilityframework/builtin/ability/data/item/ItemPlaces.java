package me.antir.abilityframework.builtin.ability.data.item;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.inventory.ActiveSlotInventoryComponent;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.ArrayList;
import java.util.List;

/**
 * Every place an item can be on an entity, as a named, fixed-order walk. Every slot is yielded every
 * time (empty ones as null) because callers diff position by position against last tick.
 *
 * <ul>
 * <li>{@link Kind#HELD}: the two active slots (hotbar or tool belt, and utility bar).</li>
 * <li>{@link Kind#WORN}: every slot of every registered {@link WornItems} source.</li>
 * <li>{@link Kind#STOWED}: the rest of the hotbar, utility bar and tool belt, backpack and storage.
 *     About 70 slots, so walked only when {@link #setScanStowed} is on (set at item load when some
 *     {@code Where} needs it) and only on a container change. Safe to flip at any time.</li>
 * </ul>
 */
public final class ItemPlaces
{
    private ItemPlaces() {}

    public enum Kind
    {
        HELD,
        WORN,
        STOWED
    }

    // ======================== PLACE NAMES ========================
    /** The active slots, which is what {@code "Where": "Held"} means. */
    public static final String HELD = "Held";

    public static final String HOTBAR = "Hotbar";
    public static final String UTILITY = "Utility";
    public static final String TOOL = "Tool";
    public static final String BACKPACK = "Backpack";
    public static final String STORAGE = "Storage";

    /** The id {@code WornItems} registers the engine's armour under. */
    public static final String ENGINE_ARMOR = "engine:armor";

    /** The authored spelling of {@link #ENGINE_ARMOR}. */
    public static final String ARMOR = "Armor";

    /** In walk order. */
    private static final String[] STOWED_PLACES = { HOTBAR, UTILITY, TOOL, BACKPACK, STORAGE };

    /** Each stowed place's container type, parallel to {@link #STOWED_PLACES}; resolved late, not at setup. */
    private static final List<Supplier<ComponentType<EntityStore, ? extends InventoryComponent>>> STOWED_TYPES = List.of(
        InventoryComponent.Hotbar::getComponentType, InventoryComponent.Utility::getComponentType,
        InventoryComponent.Tool::getComponentType, InventoryComponent.Backpack::getComponentType,
        InventoryComponent.Storage::getComponentType);

    private static volatile boolean scanStowed;

    public static void setScanStowed(boolean scan) {
        scanStowed = scan;
    }

    public static boolean scansStowed() {
        return scanStowed;
    }

    public static boolean isStowedPlace(@Nullable String place)
    {
        for (String stowed : STOWED_PLACES)
        {
            if (stowed.equals(place)) return true;
        }
        return false;
    }

    /** Every place an authored {@code Where} may name, for diagnostics. */
    public static List<String> names()
    {
        List<String> out = new ArrayList<>();
        out.add(HELD);
        out.add(ARMOR);
        out.addAll(WornItems.registered());
        for (String stowed : STOWED_PLACES) out.add(stowed);
        return out;
    }

    // ======================== THE WALK ========================
    /**
     * What a walk reports; implemented by the per-entity memory. Also a {@link Consumer} so it can be
     * passed to {@link WornItems#forEach} without allocating a method reference per tick.
     */
    public interface Visitor extends Consumer<ItemStack>
    {
        /** Opens a run of slots belonging to one place. */
        void place(String placeId, Kind kind);

        /** Null for an empty slot; never skipped. */
        default void slot(@Nullable ItemStack stack) {
            accept(stack);
        }
    }

    /** The per-tick walk: held and worn slots only. */
    public static void forEach(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, Visitor out)
    {
        if (ref == null || !ref.isValid()) return;

        // Always exactly two held slots so later positions never move. getItemInHand already covers
        // the tool belt; the utility bar is added as a second hand.
        out.place(HELD, Kind.HELD);
        out.slot(InventoryComponent.getItemInHand(access, ref));
        out.slot(activeItem(access, ref, InventoryComponent.Utility.getComponentType()));

        forEachWorn(access, ref, out);
    }

    /** Every stowed slot. Not per tick: run when a container reports a change ({@link #eachStowedContainer}). */
    public static void forEachStowed(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, Visitor out)
    {
        if (ref == null || !ref.isValid()) return;

        for (int i = 0; i < STOWED_CONTAINERS; i++) container(access, ref, out, STOWED_PLACES[i], STOWED_TYPES.get(i).get());
    }

    public static final int STOWED_CONTAINERS = STOWED_PLACES.length;

    /** Each stowed container by walk position, for attaching change listeners. */
    public static void eachStowedContainer(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                           StowedContainers out)
    {
        if (ref == null || !ref.isValid()) return;

        for (int i = 0; i < STOWED_CONTAINERS; i++) out.container(i, componentOf(access, ref, STOWED_TYPES.get(i).get()));
    }

    /** A container the entity does not have is null. */
    public interface StowedContainers
    {
        void container(int index, @Nullable ItemContainer container);
    }

    @Nullable
    private static ItemContainer componentOf(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                             ComponentType<EntityStore, ? extends InventoryComponent> type)
    {
        InventoryComponent component = access.getComponent(ref, type);
        return component != null ? component.getInventory() : null;
    }

    /** Every worn source, each opened as a place under its id. */
    private static void forEachWorn(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, Visitor out)
    {
        for (String id : WornItems.registered())
        {
            out.place(id, Kind.WORN);
            WornItems.forEach(access, ref, id, out);
        }
    }

    @Nullable
    private static ItemStack activeItem(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                        ComponentType<EntityStore, ? extends ActiveSlotInventoryComponent> type)
    {
        ActiveSlotInventoryComponent component = access.getComponent(ref, type);
        return component != null ? component.getActiveItem() : null;
    }

    /**
     * A missing container yields nothing (unlike a worn source, which always yields its full width),
     * so its appearance reads as a change.
     */
    private static void container(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, Visitor out,
                                  String placeId,
                                  ComponentType<EntityStore, ? extends InventoryComponent> type)
    {
        InventoryComponent component = access.getComponent(ref, type);
        if (component == null) return;

        ItemContainer container = component.getInventory();
        short capacity = container.getCapacity();
        if (capacity <= 0) return;

        out.place(placeId, Kind.STOWED);
        for (short slot = 0; slot < capacity; slot++) out.slot(container.getItemStack(slot));
    }
}
