package me.antir.abilityframework.builtin.ability3.combat.block;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Registry of {@link BlockingProvider}s. Registration order is query order; the first provider
 * reporting a block wins. Copy-on-write: registration happens at plugin setup, queries happen
 * per damage event.
 */
public final class BlockingProviders
{
    private static final List<BlockingProvider> PROVIDERS = new CopyOnWriteArrayList<>();

    private BlockingProviders() {}

    public static void register(@Nonnull BlockingProvider provider)
    {
        PROVIDERS.add(provider);
    }

    public static void unregister(@Nonnull BlockingProvider provider)
    {
        PROVIDERS.remove(provider);
    }

    /** First non-null {@link BlockingProvider.BlockState}, or null when nothing reports a block. */
    @Nullable
    public static BlockingProvider.BlockState query(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> victim)
    {
        for (BlockingProvider provider : PROVIDERS)
        {
            BlockingProvider.BlockState state = provider.query(accessor, victim);
            if (state != null) return state;
        }
        return null;
    }
}
