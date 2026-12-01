package me.antir.abilityframework.builtin.ability.data.cast;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.events.CastRequest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Copy-on-write registry of world-side {@link CastSource}s (registered at setup, drained every tick).
 * A source that throws is logged and skipped so it cannot silence the others.
 */
public final class CastSources
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static volatile CastSource[] sources = new CastSource[0];

    private CastSources() {}

    /** Call during module setup, before the first tick. */
    public static synchronized void register(CastSource source)
    {
        if (source == null) return;
        CastSource[] grown = Arrays.copyOf(sources, sources.length + 1);
        grown[sources.length] = source;
        sources = grown;
    }

    /** A source that throws counts as pending: a spurious gather is cheaper than dropped requests. */
    public static boolean hasPending(Store<EntityStore> store)
    {
        for (CastSource source : sources)
        {
            try
            {
                if (source.hasPending(store)) return true;
            }
            catch (RuntimeException e)
            {
                LOGGER.atWarning().withCause(e).log("cast source '%s' threw while being probed;"
                    + " gathering anyway", source.name());
                return true;
            }
        }
        return false;
    }

    public static List<CastRequest> gather(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer)
    {
        CastSource[] snapshot = sources;
        if (snapshot.length == 0) return List.of();

        Collector collector = new Collector(store, commandBuffer);
        for (CastSource source : snapshot)
        {
            collector.current = source.name();
            try
            {
                source.gather(collector);
            }
            catch (RuntimeException e)
            {
                LOGGER.atWarning().withCause(e).log("cast source '%s' threw during gather; skipping it",
                    source.name());
            }
        }
        return collector.raised();
    }

    private static final class Collector implements CastSource.GatherContext
    {
        private final List<CastRequest> requests = new ArrayList<>();
        private final Store<EntityStore> store;
        private final CommandBuffer<EntityStore> commandBuffer;

        /** Name of the source being drained; what {@link #request} stamps. */
        private String current = "World";

        Collector(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer)
        {
            this.store = store;
            this.commandBuffer = commandBuffer;
        }

        @Override
        public Store<EntityStore> store() {
            return this.store;
        }

        @Override
        public CommandBuffer<EntityStore> commands() {
            return this.commandBuffer;
        }

        @Override
        public CastRequest request(Ref<EntityStore> caster)
        {
            return new CastRequest(this.store, this.commandBuffer, caster, this.current, CastRequest.Purpose.ACTIVATE);
        }

        @Override
        public void raise(CastRequest request)
        {
            if (request != null) this.requests.add(request);
        }

        @Override
        public List<CastRequest> raised() {
            return this.requests;
        }
    }
}
