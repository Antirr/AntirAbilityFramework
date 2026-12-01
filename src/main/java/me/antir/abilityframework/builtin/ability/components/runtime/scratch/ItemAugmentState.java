package me.antir.abilityframework.builtin.ability.components.runtime.scratch;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.event.EventRegistration;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.item.ItemPlaces;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * What an entity held, wore and carried when its item grants were last worked out, and which grant
 * sources that produced. The sweep compares slot references against this and resolves extensions
 * only on a change.
 *
 * <ul>
 * <li>Reference comparison is exact: stack metadata is immutable, so a new extension means a new
 *     instance. In-place quantity and durability changes are intentionally ignored.</li>
 * <li>Active and worn slots are compared every tick; stowed containers only after one reports a
 *     change ({@link #markStowedChanged}). Separate memories, so a skipped tail never reads as emptied.</li>
 * <li>Session-local: the grants are indefinite and unsaved (see {@code ModGrant}).</li>
 * </ul>
 */
public final class ItemAugmentState implements Component<EntityStore>, Consumer<ItemStack>, ItemPlaces.Visitor, ItemPlaces.StowedContainers
{
    private static final ItemStack[] NO_STACKS = new ItemStack[0];
    private static final String[] NO_SOURCES = new String[0];
    private static final ItemPlaces.Kind[] NO_KINDS = new ItemPlaces.Kind[0];

    /** Walk position of the held item. Worn slots follow it, from index 1. */
    public static final int HELD_INDEX = 0;

    /**
     * One walk's memory. Positional, which is why {@code WornItems} sources must yield a stable
     * number of slots in a stable order.
     */
    private static final class Memory
    {
        private ItemStack[] seen = NO_STACKS;
        private String[] places = NO_SOURCES;
        private ItemPlaces.Kind[] kinds = NO_KINDS;
        private int count;

        private transient int cursor;
        private transient boolean changed;
        private transient String placeId = ItemPlaces.HELD;
        private transient ItemPlaces.Kind kind = ItemPlaces.Kind.HELD;

        void begin()
        {
            this.cursor = 0;
            this.changed = false;
        }

        void place(String placeId, ItemPlaces.Kind kind)
        {
            this.placeId = placeId;
            this.kind = kind;
        }

        void accept(@Nullable ItemStack stack)
        {
            if (this.cursor >= this.seen.length)
            {
                int grown = Math.max(8, this.seen.length * 2);
                this.seen = Arrays.copyOf(this.seen, grown);
                this.places = Arrays.copyOf(this.places, grown);
                this.kinds = Arrays.copyOf(this.kinds, grown);
            }
            this.places[this.cursor] = this.placeId;
            this.kinds[this.cursor] = this.kind;

            // Empty and absent are the same here, so switching between them is not a change.
            ItemStack value = ItemStack.isEmpty(stack) ? null : stack;
            if (this.seen[this.cursor] != value)
            {
                this.seen[this.cursor] = value;
                this.changed = true;
            }
            this.cursor++;
        }

        boolean end()
        {
            if (this.cursor != this.count)
            {
                for (int i = this.cursor; i < this.count; i++) this.seen[i] = null;
                this.count = this.cursor;
                this.changed = true;
            }
            return this.changed;
        }

        void copyInto(Memory other)
        {
            other.seen = this.seen.length > 0 ? this.seen.clone() : NO_STACKS;
            other.places = this.places.length > 0 ? this.places.clone() : NO_SOURCES;
            other.kinds = this.kinds.length > 0 ? this.kinds.clone() : NO_KINDS;
            other.count = this.count;
        }
    }

    /** Active and worn slots, compared every tick. */
    private final Memory live = new Memory();

    /** Stowed containers, walked only after one reports a change. */
    private final Memory stowed = new Memory();

    private transient Memory filling = this.live;

    /** {@code ModGrant} sources held on the item layer's behalf. */
    private String[] granted = NO_SOURCES;

    /** Ability claim sources held on the item layer's behalf. */
    private String[] abilityGranted = NO_SOURCES;

    /**
     * Ability7 modifier ids the item layer set stacks on. Null until the first regrant: the stacks persist with the
     * ability set while this memory does not, so that first pass clears every id an Augments grant names.
     */
    @Nullable
    private String[] a7Granted;

    /**
     * Set by a container's change listener (any thread), consumed by the sweep on the world thread.
     * The listener does nothing else, since nothing else is safe off-thread. Starts true so the first
     * sweep reads existing contents.
     */
    private transient volatile boolean stowedChanged = true;

    /**
     * Containers the listeners were registered on, compared by identity: {@code ensureCapacity}
     * replaces the container object.
     */
    private final transient ItemContainer[] listeningTo = new ItemContainer[ItemPlaces.STOWED_CONTAINERS];
    private final transient EventRegistration<?, ?>[] registrations = new EventRegistration<?, ?>[ItemPlaces.STOWED_CONTAINERS];

    public static ComponentType<EntityStore, ItemAugmentState> getComponentType() {
        return AbilityModule.get().getItemAugmentStateComponentType();
    }

    // ======================== THE SCAN ========================
    /** Starts a pass over the active and worn slots; each slot then arrives through {@link #accept}. */
    public void beginScan()
    {
        this.filling = this.live;
        this.live.begin();
    }

    /** Opens a run of slots belonging to one place. */
    @Override
    public void place(String placeId, ItemPlaces.Kind kind) {
        this.filling.place(placeId, kind);
    }

    /** The component is its own {@link Consumer} so the per-tick walk allocates no lambda. */
    @Override
    public void accept(@Nullable ItemStack stack) {
        this.filling.accept(stack);
    }

    /**
     * Ends the pass, clearing positions the walk no longer reaches.
     *
     * @return whether any slot differs from the last pass
     */
    public boolean endScan() {
        return this.live.end();
    }

    public int count() {
        return this.live.count;
    }

    @Nullable
    public ItemStack stackAt(int index) {
        return index >= 0 && index < this.live.count ? this.live.seen[index] : null;
    }

    /** {@code Held} for anything the last walk did not reach. */
    public String placeAt(int index) {
        return index >= 0 && index < this.live.places.length && this.live.places[index] != null
            ? this.live.places[index] : ItemPlaces.HELD;
    }

    public ItemPlaces.Kind kindAt(int index) {
        return index >= 0 && index < this.live.kinds.length && this.live.kinds[index] != null
            ? this.live.kinds[index] : ItemPlaces.Kind.HELD;
    }

    // ======================== THE STOWED SCAN ========================
    /** Called by a container's change listener, possibly off the world thread. */
    public void markStowedChanged() {
        this.stowedChanged = true;
    }

    /** Reads and clears the flag. */
    public boolean consumeStowedChanged()
    {
        if (!this.stowedChanged) return false;

        this.stowedChanged = false;
        return true;
    }

    /** @return whether any stowed slot differs from the last stowed walk */
    public boolean scanStowed(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        this.filling = this.stowed;
        this.stowed.begin();
        ItemPlaces.forEachStowed(access, ref, this);
        boolean moved = this.stowed.end();
        this.filling = this.live;
        return moved;
    }

    public int stowedCount() {
        return this.stowed.count;
    }

    @Nullable
    public ItemStack stowedStackAt(int index) {
        return index >= 0 && index < this.stowed.count ? this.stowed.seen[index] : null;
    }

    /** Every stowed position is {@link ItemPlaces.Kind#STOWED}. */
    public String stowedPlaceAt(int index) {
        return index >= 0 && index < this.stowed.places.length && this.stowed.places[index] != null
            ? this.stowed.places[index] : ItemPlaces.STORAGE;
    }

    // ======================== LISTENING ========================
    /**
     * Keeps a change listener on each stowed container, re-registering when a container object is
     * replaced. The component is its own callback so the walk allocates nothing.
     */
    public void ensureListening(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref) {
        ItemPlaces.eachStowedContainer(access, ref, this);
    }

    @Override
    public void container(int index, @Nullable ItemContainer container)
    {
        if (index < 0 || index >= this.listeningTo.length || this.listeningTo[index] == container) return;

        EventRegistration<?, ?> previous = this.registrations[index];
        if (previous != null) previous.unregister();

        this.listeningTo[index] = container;
        // The listener may run off the world thread, so it only sets the flag.
        this.registrations[index] = container == null ? null
            : container.registerChangeEvent(event -> markStowedChanged());
    }

    // ======================== WHAT IS GRANTED ========================
    /** What the next change has to lift. */
    public String[] granted() {
        return this.granted;
    }

    public void setGranted(String[] sources) {
        this.granted = sources != null && sources.length > 0 ? sources : NO_SOURCES;
    }

    /** Kept apart from {@link #granted}: ability claims are revoked by (source, ability), mods by source. */
    public String[] abilityGranted() {
        return this.abilityGranted;
    }

    public void setAbilityGranted(String[] sources) {
        this.abilityGranted = sources != null && sources.length > 0 ? sources : NO_SOURCES;
    }

    /** The Ability7 modifier ids the last regrant set, or null before the first one. */
    @Nullable
    public String[] a7Granted() {
        return this.a7Granted;
    }

    public void setA7Granted(String[] ids) {
        this.a7Granted = ids != null ? ids : NO_SOURCES;
    }

    @Override
    public Component<EntityStore> clone()
    {
        ItemAugmentState copy = new ItemAugmentState();
        this.live.copyInto(copy.live);
        this.stowed.copyInto(copy.stowed);
        copy.granted = this.granted.length > 0 ? this.granted.clone() : NO_SOURCES;
        copy.abilityGranted = this.abilityGranted.length > 0 ? this.abilityGranted.clone() : NO_SOURCES;
        copy.a7Granted = this.a7Granted != null ? this.a7Granted.clone() : null;
        // Listeners deliberately not copied; the copy re-listens on its first sweep.
        return copy;
    }

    @Override
    public String toString()
    {
        return "ItemAugmentState{slots=" + this.live.count + ", stowed=" + this.stowed.count
            + ", granted=" + this.granted.length + ", abilities=" + this.abilityGranted.length + "}";
    }
}
