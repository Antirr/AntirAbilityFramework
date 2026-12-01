package me.antir.abilityframework.builtin.ability7.core.status;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/**
 * The handle to one typed status: its name, its interned id (shared with {@code StatusSet} rows and
 * every {@code Status(Name)} formula) and its component type. Made only by {@link Statuses#register}.
 */
public final class StatusType<S extends Status>
{
    private final String name;
    private final int id;
    private final ComponentType<EntityStore, S> componentType;
    private final Supplier<S> factory;
    private final Statuses.Lifetime lifetime;
    private final boolean lapsing;
    private final boolean held;

    StatusType(String name, int id, ComponentType<EntityStore, S> componentType, Supplier<S> factory,
               Statuses.Lifetime lifetime, boolean lapsing, boolean held)
    {
        this.name = name;
        this.id = id;
        this.componentType = componentType;
        this.factory = factory;
        this.lifetime = lifetime;
        this.lapsing = lapsing;
        this.held = held;
    }

    public String name() {
        return name;
    }

    public int id() {
        return id;
    }

    public ComponentType<EntityStore, S> componentType() {
        return componentType;
    }

    public Statuses.Lifetime lifetime() {
        return lifetime;
    }

    /** Whether it can run out by itself ({@link Status.Lapsing}). */
    public boolean lapsing() {
        return lapsing;
    }

    /** Whether it takes a deadline and a cast binding ({@link Held}), so {@code Seconds} means something. */
    public boolean held() {
        return held;
    }

    /** A default instance, for the generic {@code Status} op. */
    public S create() {
        return factory.get();
    }

    /** The status worn by {@code ref}, or null when it has none or it has lapsed. */
    @Nullable
    public S get(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, long now)
    {
        if (ref == null || !ref.isValid()) return null;
        S s = access.getComponent(ref, componentType);
        if (s == null) return null;
        if (s instanceof Status.Lapsing l && l.lapsed(access, ref, now)) return null;
        return s;
    }

    public boolean has(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, long now) {
        return get(access, ref, now) != null;
    }

    @Override
    public String toString() {
        return "StatusType{" + name + "}";
    }
}
