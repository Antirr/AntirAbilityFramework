package me.antir.abilityframework.builtin.ability3.component.resource;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

/**
 * Tick-scoped get-or-create dedup for component writes from actions — the single native way
 * to attach-or-fetch a component so two writers hitting the same entity in one tick can never
 * double-add.
 *
 * <h2>Why this exists</h2>
 * A {@link CommandBuffer} {@code getComponent} reads only the <b>committed</b> store, never the
 * buffer's own pending queue — and so does the engine's built-in {@code ensureAndGetComponent}.
 * So the idiom {@code getComponent(); if (null) addComponent();} is blind to a component another
 * action already queued this tick: both writers see {@code null}, both queue an {@code addComponent},
 * and the second flush throws {@code IllegalArgumentException: Entity already contains component
 * type: ...}, killing the world thread. This bit Pull Orb when two {@code arcane_blue_orb}s both
 * {@code Pull}-ed their shared owner ({@code IncludeOwner}) in one construct tick.
 *
 * <h2>What this does</h2>
 * All constructs in a chunk share one command buffer flushed once per tick (see
 * {@code EntityTickingSystem.doTick}), and the ability context is pooled + {@code reset()} between
 * every construct — so the dedup state cannot live on the context, only in a per-store tick-scoped
 * registry like this one. {@link #ensure} returns the committed component if present, else the
 * <b>same pending instance</b> any earlier writer created this tick, else creates one (a single
 * queued add) and records it. Two orbs pulling the owner now mutate one shared
 * {@code KnockbackComponent} (last-writer-wins for stateless velocity); two actions tagging one
 * target's {@code AbilityData} now <b>merge</b> onto one instance instead of racing.
 *
 * <h2>Why the queued write is a put, not an add</h2>
 * Dedup inside the framework is not enough, because the ENGINE queues attaches of the same
 * components on the same buffer and cannot be taught about this map. {@code DamageEntityInteraction}
 * is the live example: a native attack with a {@code Knockback} in its {@code DamageEffects} does
 * {@code getComponent(); if (null) putComponent(new KnockbackComponent())} and only THEN dispatches
 * the damage event — so every damage system that runs off that hit (the melee clash shove, any
 * {@code DealDamage} recoil) sees a still-empty store and queues its own attach behind the engine's
 * pending one. On flush the engine's put attaches the component and our add finds it already there:
 * {@code IllegalArgumentException: Entity already contains component type} on the world thread.
 * Queuing a {@code putComponent} instead makes the write add-or-replace, so a foreign attach queued
 * either side of ours can never crash the tick — the later write simply wins the component.
 *
 * <h2>Bounds</h2>
 * Fully fixes the sequential shared-buffer collision (the real crash), both between two framework
 * writers and against the engine's own attaches. The parallel {@code fork()}/{@code mergeParallel()}
 * path still races at merge — each fork has its own map — but it now clobbers rather than throws,
 * and it is off by default. Entries are dropped wholesale when the tick advances, so the map only
 * ever holds one tick of pending writes.
 */
public class PendingComponents implements Resource<EntityStore>
{
    private long tick = Long.MIN_VALUE;
    // Primitive-keyed + open-addressing: the create path allocates only the component itself
    // (no key boxing, no per-entry node), and clear() retains the backing arrays across ticks —
    // so heavy AoE (many entities pulled/marked in close succession) adds no extra garbage.
    private final Long2ObjectOpenHashMap<Component<EntityStore>> pending = new Long2ObjectOpenHashMap<>();

    public static ResourceType<EntityStore, PendingComponents> getResourceType() {
        return AbilitiesModule.pendingComponentsType();
    }

    /**
     * Committed component if present, else the shared pending instance for this (entity, type,
     * tick), else a freshly created one — queued for attach exactly once. Never null (mirrors
     * {@code CommandBuffer.addComponent}).
     */
    @SuppressWarnings("unchecked")
    public <T extends Component<EntityStore>> T ensure(CommandBuffer<EntityStore> cb, Ref<EntityStore> ref, ComponentType<EntityStore, T> type, long currentTick)
    {
        T committed = cb.getComponent(ref, type);
        if (committed != null) return committed;

        if (currentTick != tick)
        {
            pending.clear();
            tick = currentTick;
        }

        long key = (((long) ref.getIndex()) << 20) | (type.getIndex() & 0xFFFFFL);
        Component<EntityStore> existing = pending.get(key);
        if (existing != null) return (T) existing;

        // put, not add: an engine attach of this same component may already sit in this buffer
        // (see the class javadoc), and an add behind it throws on flush.
        T created = cb.getStore().getRegistry().createComponent(type);
        cb.putComponent(ref, type, created);
        pending.put(key, created);
        return created;
    }

    /**
     * Convenience for callers without an {@code AbilityContext} (tick systems, dispatch helpers):
     * sources the current tick from the store and delegates to {@link #ensure}. Prefer
     * {@code ctx.ensureComponent(...)} inside actions.
     */
    public static <T extends Component<EntityStore>> T ensure(ComponentAccessor<EntityStore> store,
                                                              CommandBuffer<EntityStore> cb,
                                                              Ref<EntityStore> ref,
                                                              ComponentType<EntityStore, T> type)
    {
        long tick = store.getExternalData().getWorld().getTick();
        return store.getResource(getResourceType()).ensure(cb, ref, type, tick);
    }

    @Override
    public Resource<EntityStore> clone() {
        return new PendingComponents();
    }
}
