package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * A marker whose whole reaction is "veto the carrier's {@link ISuppressibleMarker target mark}
 * while I'm attached": on attach it pushes its {@link #suppressionKey} into the carrier's target
 * mark ({@link MarkerSuppression} creates a bare carrier when absent), on detach it lifts the key
 * again. A subclass just names its key and points at the mark it suppresses — no per-technique
 * system. The target mark type is a type parameter so the framework stays agnostic of any concrete
 * suppressible mark; content plugins bind {@code M} to their own mark (e.g. a domain's sure-hit
 * designation) by overriding {@link #targetType()} / {@link #createTarget()} / {@link #suppressionOnly()}.
 *
 * @param <M> the suppressible mark this suppressor vetoes
 */
public abstract class SuppressorMarker<M extends Marker & ISuppressibleMarker> extends Marker
{
    /** The keyed suppression source this marker owns (one key per technique; multiple compose). */
    protected abstract String suppressionKey();

    /** The component type of the mark this suppressor vetoes. */
    protected abstract ComponentType<EntityStore, M> targetType();

    /** Builds a bare target mark when the carrier has none yet (suppression may precede the mark). */
    protected abstract Supplier<M> createTarget();

    /** Whether a target mark carrying no keys is nothing but a suppression carrier, safe to drop. */
    protected abstract Predicate<M> suppressionOnly();

    @Override
    public void onAttached(Ref<EntityStore> carrier, Store<EntityStore> store, CommandBuffer<EntityStore> commands)
    {
        MarkerSuppression.suppress(store, commands, carrier, targetType(), createTarget(), suppressionKey());
    }

    @Override
    public void onDetached(Ref<EntityStore> carrier, Store<EntityStore> store, CommandBuffer<EntityStore> commands)
    {
        MarkerSuppression.unsuppress(store, commands, carrier, targetType(), suppressionKey(), suppressionOnly());
    }
}
