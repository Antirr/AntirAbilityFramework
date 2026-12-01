package me.antir.abilityframework.builtin.ability3.core.runner;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;

import java.util.ArrayDeque;

/**
 * Per-world runner pool + pending-attach ledger. Worlds tick on their own thread, so no
 * synchronization.
 *
 * <p>The ledger solves the command-buffer double-add: an {@code addComponent} is
 * invisible to {@code getComponent} until the buffer is consumed (the MoveBar lesson),
 * so two suspending casts on one entity in one tick would queue two adds and the second
 * consume would throw. {@link #runnersFor} therefore remembers same-tick pending
 * components per entity and hands the SAME instance back.
 */
public class RunnerService implements Resource<EntityStore>
{
    private final ArrayDeque<Runner> pool = new ArrayDeque<>();
    private final Int2ObjectOpenHashMap<Runners> pendingAdds = new Int2ObjectOpenHashMap<>();
    private long pendingTick = Long.MIN_VALUE;

    // Second pool + second ledger for CastState, deliberately in ONE resource rather than a twin
    // class: the pending-attach discipline below is subtle enough that two implementations of it
    // would eventually disagree, and both containers need exactly the same one.
    private final ArrayDeque<Cast> castPool = new ArrayDeque<>();
    private final Int2ObjectOpenHashMap<CastState> pendingCastAdds = new Int2ObjectOpenHashMap<>();
    private long pendingCastTick = Long.MIN_VALUE;

    public static ResourceType<EntityStore, RunnerService> getResourceType() {
        return AbilitiesModule.runnerServiceType();
    }

    public Runner acquire()
    {
        Runner runner = pool.pollFirst();
        return runner != null ? runner : new Runner();
    }

    public void release(Runner runner)
    {
        runner.reset();
        pool.addFirst(runner);
    }

    public Cast acquireCast()
    {
        Cast cast = castPool.pollFirst();
        return cast != null ? cast : new Cast();
    }

    public void release(Cast cast)
    {
        cast.reset();
        castPool.addFirst(cast);
    }

    /** {@link #runnersFor}, for {@link CastState}. */
    public CastState castsFor(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, long tick, boolean create)
    {
        CastState live = commandBuffer.getComponent(owner, CastState.getComponentType());
        if (live != null) return live;
        if (tick != pendingCastTick)
        {
            pendingCastAdds.clear();
            pendingCastTick = tick;
        }
        CastState pending = pendingCastAdds.get(owner.getIndex());
        if (pending != null || !create) return pending;
        pending = new CastState();
        commandBuffer.addComponent(owner, CastState.getComponentType(), pending);
        pendingCastAdds.put(owner.getIndex(), pending);
        return pending;
    }

    /**
     * The entity's live {@link Runners} component, a same-tick pending one, or (when
     * {@code create}) a fresh one queued for attach. Null only when absent and
     * {@code create} is false.
     */
    public Runners runnersFor(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, long tick, boolean create)
    {
        Runners live = commandBuffer.getComponent(owner, Runners.getComponentType());
        if (live != null) return live;
        if (tick != pendingTick)
        {
            pendingAdds.clear();
            pendingTick = tick;
        }
        Runners pending = pendingAdds.get(owner.getIndex());
        if (pending != null || !create) return pending;
        pending = new Runners();
        commandBuffer.addComponent(owner, Runners.getComponentType(), pending);
        pendingAdds.put(owner.getIndex(), pending);
        return pending;
    }

    @Override
    public Resource<EntityStore> clone() {
        return new RunnerService();
    }
}
