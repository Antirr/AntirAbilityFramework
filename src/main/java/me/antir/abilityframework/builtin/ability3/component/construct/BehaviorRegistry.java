package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The one place that knows every construct-behavior component type — the behavior sibling of
 * {@code MarkerRegistry}. Each behavior is its own {@link ComponentType}; registering it here records
 * the type by class so {@link ConstructBehavior#getComponentType()} can resolve it, and so
 * BuilderSystem can fan the attach/detach hooks over exactly the behaviors an entity carries via
 * {@link #all()} — adding a new behavior never touches the attach list.
 *
 * <p>Registration order is preserved (a {@link LinkedHashMap}), which is also the order the plugin
 * registers the per-type ticking systems in, so it is the tie-break when two behaviors share a stage
 * and declare no explicit ordering between them.
 */
public final class BehaviorRegistry
{
    private static final Map<Class<?>, ComponentType<EntityStore, ? extends ConstructBehavior>> TYPES = new LinkedHashMap<>();

    private BehaviorRegistry() {}

    /** Registers a behavior component AND records its type for {@link #typeOf} / {@link #all}. */
    public static <B extends ConstructBehavior> ComponentType<EntityStore, B> register(
        ComponentRegistryProxy<EntityStore> proxy, Class<B> type, Supplier<B> factory)
    {
        ComponentType<EntityStore, B> componentType = proxy.registerComponent(type, factory);
        TYPES.put(type, componentType);
        return componentType;
    }

    /** The registered component type for a behavior class (its {@link ConstructBehavior#getComponentType()}). */
    public static ComponentType<EntityStore, ? extends ConstructBehavior> typeOf(Class<?> behaviorClass)
    {
        ComponentType<EntityStore, ? extends ConstructBehavior> type = TYPES.get(behaviorClass);
        if (type == null) throw new IllegalStateException("unregistered construct behavior: " + behaviorClass.getName());
        return type;
    }

    /**
     * The component type for a behavior class, or null when it isn't an entity component — a
     * bake-time config sibling (SureHit) that does its work through {@code bake}, never as an
     * attached component. Every runtime behavior (Projectile, Barrier, the ticked ones) IS a
     * registered component, so {@link #typeOf} suffices for them.
     */
    public static ComponentType<EntityStore, ? extends ConstructBehavior> typeOrNull(Class<?> behaviorClass)
    {
        return TYPES.get(behaviorClass);
    }

    /** Every registered behavior type, in registration order — for the spawn-time attach/detach fan-out. */
    public static List<ComponentType<EntityStore, ? extends ConstructBehavior>> all() {
        return List.copyOf(TYPES.values());
    }

    /**
     * Clones the prototype and puts it on the holder under its own type. Unchecked because the type
     * is recovered from the instance's class, not carried statically — safe: {@code behavior} IS an
     * instance of the class its registered type stores.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void attach(Holder<EntityStore> holder, ConstructBehavior prototype)
    {
        holder.putComponent((ComponentType) typeOf(prototype.getClass()), prototype.clone());
    }

    /** Reads the behavior of {@code type} an entity carries, or null. */
    @SuppressWarnings("unchecked")
    public static <B extends ConstructBehavior> B get(Store<EntityStore> store,
        com.hypixel.hytale.component.Ref<EntityStore> ref, Class<B> type)
    {
        return (B) store.getComponent(ref, (ComponentType<EntityStore, ? extends ConstructBehavior>) typeOf(type));
    }
}
