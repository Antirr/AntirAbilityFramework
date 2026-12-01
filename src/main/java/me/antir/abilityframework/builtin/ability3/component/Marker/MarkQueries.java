package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

/**
 * The framework-generic "is this entity marked by that owner?" read, used by the {@code Marked}
 * query and homing constructs' {@code RequireMark} gate. It always honours the plain generic
 * {@link Marker} ({@code MarkTarget}'s designation); content plugins that add their own richer
 * suppressible/expiring marks (e.g. a domain's sure-hit designation) register an extra
 * {@link Provider} so those marks count too, without the framework knowing the concrete type.
 */
public final class MarkQueries
{
    /** An additional source of "marked by owner" state contributed by a content plugin. */
    @FunctionalInterface
    public interface Provider
    {
        boolean markedBy(CommandBuffer<EntityStore> commands, Ref<EntityStore> entity, UUID owner, long tick);
    }

    private static final List<Provider> providers = new CopyOnWriteArrayList<>();

    private MarkQueries() {}

    /** Registers an extra mark source (idempotent-friendly; call once at plugin setup). */
    public static void addProvider(Provider provider)
    {
        if (provider != null) providers.add(provider);
    }

    /** Whether the entity carries a non-expired generic mark — or any provider mark — from the owner. */
    public static boolean markedBy(CommandBuffer<EntityStore> commands, Ref<EntityStore> entity, UUID owner, long tick)
    {
        BasicMarker generic = commands.getComponent(entity, BasicMarker.genericType());
        if (generic != null && generic.isFrom(owner) && !generic.expired(tick)) return true;

        for (Provider provider : providers)
            if (provider.markedBy(commands, entity, owner, tick)) return true;

        return false;
    }
}
