package me.antir.abilityframework.builtin.radial;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;

/**
 * The live entity handle every {@link RadialNode} is resolved against.
 *
 * <p>Nodes are declared once when the wheel opens but the wheel can stay up for the whole of a
 * hold, so a node that captured a cooldown or a resource balance at construction would be showing
 * a stale number by the time the player read it. Passing the ref/store in on every resolve instead
 * makes a node a pure QUESTION and the answer re-read on each frame.
 *
 * <p>Deliberately knows nothing about abilities, books or loadouts. It is an entity, a store and
 * the clock — everything a slice needs beyond that is the caller's to fetch, which is what lets
 * this wheel serve a mod that has no ability system at all.
 *
 * <p>{@link #tick()} and {@link #tps()} are memoised because a frame resolves up to
 * {@link ui.RadialFrame#TOTAL_SLOTS} slices and a cooldown badge on each of them would otherwise
 * walk to the world for the same number twenty-seven times.
 */
public final class RadialContext
{
    @Nonnull
    private final Ref<EntityStore> ref;
    @Nonnull
    private final Store<EntityStore> store;
    /** Where component WRITES go; the store itself unless a caller handed over its buffer. */
    @Nonnull
    private final ComponentAccessor<EntityStore> writer;

    private long tick = Long.MIN_VALUE;
    private int tps;

    public RadialContext(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store)
    {
        this(ref, store, store);
    }

    /**
     * The same, with somewhere other than the store to write to.
     *
     * <p>A wheel's clicks arrive as UI events, which are not system ticks, so writing to the
     * committed store is legal and is what every slice has always done. A wheel RELEASED onto a
     * slice is different: that runs from inside an interaction's tick, which is inside the store's
     * own processing, and a {@code Store.ensureAndGetComponent} there throws "Store is currently
     * processing!" and takes the whole interaction chain down with it.
     *
     * <p>Rather than make every node learn which of the two it is being run from, the CALLER hands
     * over the accessor that is legal where it stands and nodes write through {@link #writer()}.
     * Reads are unaffected — {@link #store()} is always safe and always current.
     */
    public RadialContext(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                         @Nonnull ComponentAccessor<EntityStore> writer)
    {
        this.ref = ref;
        this.store = store;
        this.writer = writer;
    }

    /**
     * Where a slice's component writes belong.
     *
     * <p>The store for a click, an interaction's command buffer for a release. Use it for anything
     * that PUTS a component; {@link #store()} stays the right door for reading.
     */
    @Nonnull
    public ComponentAccessor<EntityStore> writer() {
        return writer;
    }

    @Nonnull
    public Ref<EntityStore> ref() {
        return ref;
    }

    @Nonnull
    public Store<EntityStore> store() {
        return store;
    }

    /** True while the entity still exists — every node body should bail on false. */
    public boolean isValid() {
        return ref.isValid();
    }

    /** Current world tick — what cooldown projections are measured against. */
    public long tick()
    {
        if (tick == Long.MIN_VALUE) resolveClock();
        return tick;
    }

    public int tps()
    {
        if (tick == Long.MIN_VALUE) resolveClock();
        return tps;
    }

    private void resolveClock()
    {
        tick = store.getExternalData().getWorld().getTick();
        tps = store.getExternalData().getWorld().getTps();
    }
}
