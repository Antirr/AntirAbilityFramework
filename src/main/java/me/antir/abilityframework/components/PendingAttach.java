package me.antir.abilityframework.components;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import me.antir.abilityframework.AbilityFrameworkPlugin;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/**
 * Tick-scoped get-or-create for a component an ACTION attaches — the only sanctioned way to
 * attach-or-fetch from inside a cast.
 *
 * <h2>Why the obvious idiom is wrong</h2>
 * A {@code CommandBuffer}'s {@code getComponent} reads only the COMMITTED store, and the engine's
 * {@code ensureAndGetComponent} is built on exactly that read — so it is blind to an attach the same
 * buffer already has queued. Two casts landing on one entity in one tick both see null, both queue
 * an add, and the second flush throws {@code Entity already contains component type} on the world
 * thread.
 *
 * <p>That is not hypothetical for cooldowns: an ability that triggers another one, or two input
 * slots resolving in the same tick, both spend a charge on the same entity's {@code AbilityCooldownsComponent}
 * before either add has flushed. Without this the first spend is silently lost at best and the world
 * thread dies at worst.
 *
 * <h2>Why the queued write is a put</h2>
 * Deduping among framework writers is not enough — the ENGINE queues attaches of the same components
 * on the same buffer and cannot be taught about this map. A {@code putComponent} is add-or-replace,
 * so a foreign attach queued either side of ours can never crash the tick.
 *
 * <p>Entries are dropped wholesale when the tick advances, so the map only ever holds one tick of
 * pending writes.
 */
public final class PendingAttach implements Resource<EntityStore>
{
    private long tick = Long.MIN_VALUE;

    /**
     * Primitive-keyed and open-addressed: the create path allocates only the component itself, and
     * {@code clear()} keeps the backing arrays across ticks, so a heavy tick adds no extra garbage.
     */
    private final Long2ObjectOpenHashMap<Component<EntityStore>> pending = new Long2ObjectOpenHashMap<>();

    /**
     * Registered by the PARENT plugin rather than by any module, because the base itself now attaches
     * through this — {@code MovementOverrides} does — and because a module registering it would make
     * every other module's attaches depend on that module's load order.
     */
    @Nullable
    public static ResourceType<EntityStore, PendingAttach> getResourceType() {
        return AbilityFrameworkPlugin.pendingAttachType();
    }

    /**
     * The committed component if present, else the SAME pending instance an earlier writer created
     * this tick, else a fresh one — queued for attach exactly once.
     *
     * <p>The factory rather than the registry's own supplier so this works through a bare
     * {@link ComponentAccessor}: an action never holds the {@code Store} the registry hangs off.
     */
    @SuppressWarnings("unchecked")
    public <T extends Component<EntityStore>> T ensure(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                                       ComponentType<EntityStore, T> type, Supplier<T> factory,
                                                       long currentTick)
    {
        T committed = access.getComponent(ref, type);
        if (committed != null) return committed;

        if (currentTick != this.tick)
        {
            this.pending.clear();
            this.tick = currentTick;
        }

        long key = (((long) ref.getIndex()) << 20) | (type.getIndex() & 0xFFFFFL);
        Component<EntityStore> existing = this.pending.get(key);
        if (existing != null) return (T) existing;

        T created = factory.get();
        access.putComponent(ref, type, created);
        this.pending.put(key, created);
        return created;
    }

    /**
     * The committed component, or the one an earlier writer queued THIS tick, or null. Creates
     * nothing.
     *
     * <p>The read half of {@link #ensure}, and it exists because the write half changes what "does
     * this entity have one" means for the rest of the tick. An ability that marks a target and then
     * hits it — in one action list, which is how anyone would write it — queues the mark's attach and
     * then asks whether the target is marked; a plain {@code getComponent} answers no, and the mark
     * the ability just placed does not react to the blow it was placed for.
     */
    @SuppressWarnings("unchecked")
    @Nullable
    public <T extends Component<EntityStore>> T peek(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                                     ComponentType<EntityStore, T> type, long currentTick)
    {
        T committed = access.getComponent(ref, type);
        if (committed != null) return committed;
        if (currentTick != this.tick) return null;

        long key = (((long) ref.getIndex()) << 20) | (type.getIndex() & 0xFFFFFL);
        return (T) this.pending.get(key);
    }

    /** As above, sourcing the resource from the accessor. Null when the resource is not registered. */
    @Nullable
    public static <T extends Component<EntityStore>> T find(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                                            ComponentType<EntityStore, T> type, long currentTick)
    {
        ResourceType<EntityStore, PendingAttach> resourceType = getResourceType();
        if (resourceType == null) return access.getComponent(ref, type);
        return access.getResource(resourceType).peek(access, ref, type, currentTick);
    }

    /**
     * As above, sourcing the resource from the accessor. Returns a DETACHED instance when the
     * resource is not registered — an unregistered framework is a test harness, and answering with
     * something writable there beats throwing.
     */
    public static <T extends Component<EntityStore>> T attach(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                                              ComponentType<EntityStore, T> type, Supplier<T> factory,
                                                              long currentTick)
    {
        ResourceType<EntityStore, PendingAttach> resourceType = getResourceType();
        if (resourceType == null) return factory.get();
        return access.getResource(resourceType).ensure(access, ref, type, factory, currentTick);
    }

    @Override
    public Resource<EntityStore> clone() {
        return new PendingAttach();
    }
}
