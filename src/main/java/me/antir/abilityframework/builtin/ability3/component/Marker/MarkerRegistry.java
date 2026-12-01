package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The one place that knows every marker component type. Register a marker through
 * {@link #register} instead of the raw {@code proxy.registerComponent}, and it is
 * automatically covered by {@code MarkerSystems.ClearOnDeath} (via {@link #all}) — adding a new
 * marker never touches the death-clear list again.
 *
 * <p>Backed by a {@link LinkedHashSet} keyed on the (singleton) {@link ComponentType}, so it is
 * idempotent: registration inside a once-guard or re-run per setup/reload both leave exactly one
 * entry per marker, in registration order.
 */
public final class MarkerRegistry
{
    private static final Set<ComponentType<EntityStore, ? extends Marker>> TYPES = new LinkedHashSet<>();
    /** Authored name -> type, so JSON can attach a mark by id without a per-marker action. */
    private static final Map<String, ComponentType<EntityStore, ? extends Marker>> BY_NAME = new LinkedHashMap<>();

    private MarkerRegistry() {}

    /**
     * Registers a SESSION-LOCAL marker and records it for {@link #all}. Its authored name — what
     * JSON addresses it by — is the class's simple name.
     */
    public static <M extends Marker> ComponentType<EntityStore, M> register(
        ComponentRegistryProxy<EntityStore> proxy, Class<M> type, Supplier<M> factory)
    {
        return register(proxy, type, type.getSimpleName(), factory);
    }

    /** As above with an explicit authored name, for a marker whose class name is not its id. */
    public static <M extends Marker> ComponentType<EntityStore, M> register(
        ComponentRegistryProxy<EntityStore> proxy, Class<M> type, String name, Supplier<M> factory)
    {
        ComponentType<EntityStore, M> componentType = proxy.registerComponent(type, factory);
        TYPES.add(componentType);
        BY_NAME.put(name, componentType);
        return componentType;
    }

    /**
     * Registers a PERSISTENT marker — one that survives a relog, saved under {@code persistId}.
     *
     * <p>Reserve this for marks a stance OWNS and takes back down itself: a persistent channel's
     * technique marker, a permanent brand. A marker with a real {@code expiryTick} should stay
     * session-local, because that field is an ABSOLUTE world tick and nothing guarantees the tick
     * counter means the same thing in the next session — a saved countdown is a saved lie. The
     * markers that want persistence are the {@code expiryTick == 0} ones, whose lifetime is
     * somebody else's job.
     */
    public static <M extends Marker> ComponentType<EntityStore, M> registerPersistent(
        ComponentRegistryProxy<EntityStore> proxy, Class<M> type, String name, String persistId, BuilderCodec<M> codec)
    {
        ComponentType<EntityStore, M> componentType = proxy.registerComponent(type, persistId, codec);
        TYPES.add(componentType);
        BY_NAME.put(name, componentType);
        return componentType;
    }

    /** The marker type JSON addresses by this name, or null — the generic apply/remove door. */
    public static ComponentType<EntityStore, ? extends Marker> byName(String name) {
        return BY_NAME.get(name);
    }

    /** Every authored marker name, in registration order — for link-time error messages. */
    public static Set<String> names() {
        return Set.copyOf(BY_NAME.keySet());
    }

    /** Records an already-registered marker type (idempotent) — for markers registered elsewhere. */
    public static void track(ComponentType<EntityStore, ? extends Marker> type) {
        TYPES.add(type);
    }

    /** Snapshot of every registered marker type, in registration order. */
    public static List<ComponentType<EntityStore, ? extends Marker>> all() {
        return List.copyOf(TYPES);
    }
}
