package me.antir.abilityframework.castbench;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.castbench.CastBenchComponents.ActiveCast;
import me.antir.abilityframework.castbench.CastBenchComponents.CastFields;
import me.antir.abilityframework.castbench.CastBenchComponents.CastState;

import javax.annotation.Nonnull;

/**
 * The per-tick cast work, once per holder layout. Both run the same {@link #advance}; they differ
 * only in which entities the query reaches and in who pays for archetype moves.
 */
public final class CastBenchSystems
{
    private static final int RUNG_TICKS = 18;
    private static final int MAX_RUNG = 3;

    private CastBenchSystems() {}

    /** Advances a live cast one tick. Returns true when it ended this tick. */
    static boolean advance(CastFields c, CastBenchState s)
    {
        s.activeSum++;
        int now = s.now;
        int elapsed = now - c.startTick;
        int rung = Math.min(MAX_RUNG, elapsed / RUNG_TICKS);
        if (rung != c.rung)
        {
            c.rung = rung;
            c.rungStartTick = now;
        }
        c.charge = Math.min(1f, elapsed / (float) (c.endTick - c.startTick + 1));
        c.lastChainTick = now;
        if (now < c.endTick) return false;

        c.active = false;
        c.phase = 0;
        c.reason = 1;
        return true;
    }

    /** Every caster carries {@link CastState}; the system visits all of them and skips idle ones. */
    public static final class AlwaysTick extends EntityTickingSystem<EntityStore>
    {
        private Query<EntityStore> query;

        @Nonnull
        @Override
        public Query<EntityStore> getQuery()
        {
            if (query == null) query = Query.and(CastBench.tagType(), CastBench.castStateType());
            return query;
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            CastState c = chunk.getComponent(index, CastBench.castStateType());
            if (c == null || !c.active) return;
            advance(c, store.getResource(CastBench.stateType()));
        }
    }

    /**
     * Only casting (or lingering) entities carry {@link ActiveCast}. When a cast ends the component
     * stays for {@code linger} ticks so a quick follow-up can reuse it, then it is removed.
     */
    public static final class ToggleTick extends EntityTickingSystem<EntityStore>
    {
        private Query<EntityStore> query;

        @Nonnull
        @Override
        public Query<EntityStore> getQuery()
        {
            if (query == null) query = Query.and(CastBench.tagType(), CastBench.activeCastType());
            return query;
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            ActiveCast c = chunk.getComponent(index, CastBench.activeCastType());
            if (c == null) return;
            CastBenchState s = store.getResource(CastBench.stateType());
            s.presentSum++;
            if (c.active)
            {
                if (!advance(c, s)) return;
                c.lingerUntil = s.now + s.mode().linger();
            }
            if (s.now < c.lingerUntil) return;

            commandBuffer.removeComponent(chunk.getReferenceTo(index), CastBench.activeCastType());
            s.removes++;
        }
    }
}
