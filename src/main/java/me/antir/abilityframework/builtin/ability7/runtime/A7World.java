package me.antir.abilityframework.builtin.ability7.runtime;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.logger.HytaleLogger;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.world.BlockJobs;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Per-world runtime: the pooled effect contexts, the sinks, and the event queue. One per world
 * store; everything here is touched only on that world's thread.
 */
public final class A7World implements Resource<EntityStore>
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    /** Nesting a hook may count on ({@link #canNest}); the pool grows past it rather than failing a cast. */
    private static final int NEST_DEPTH = 8;
    /** Past this the hooks are recursing without end, and acquiring fails. */
    private static final int MAX_DEPTH = 32;

    private EffectContext[] pool = new EffectContext[NEST_DEPTH];
    private int depth;
    /** Where ops write. Swapped with {@link #draining} by each flush pass. */
    public Sinks sinks = new Sinks();
    private Sinks draining = new Sinks();
    /** Ticks in a row a flush has ended with work still in {@link #sinks} (carried to the next). */
    int carriedTicks;
    /** Paced structures and placements waiting to be put back. */
    public final BlockJobs blocks = new BlockJobs();
    /**
     * Every owned entity with an {@code Area} (a barrier, a ward), so a read that asks "which areas stand near here"
     * finds the bodiless ones the engine's spatial index never holds. Pruned as it is read.
     */
    public final java.util.ArrayList<Ref<EntityStore>> areaHolders = new java.util.ArrayList<>();

    /** The live members of {@link #areaHolders}, dropping the gone ones. */
    public java.util.List<Ref<EntityStore>> areaHolders()
    {
        areaHolders.removeIf(r -> r == null || !r.isValid());
        return areaHolders;
    }

    // ---- queued Send events, run by the flush with a fresh context ----
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] evTarget = new Ref[8];
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] evSender = new Ref[8];
    int[] evId = new int[8];
    int evCount;

    /**
     * A context for one hook run. Contexts nest (an end hook run from inside a guard), so they come
     * from a small depth-indexed pool rather than being shared.
     */
    public EffectContext acquire()
    {
        if (depth == pool.length)
        {
            if (depth >= MAX_DEPTH) throw new IllegalStateException("ability hooks nested deeper than " + MAX_DEPTH);
            if (pool.length == NEST_DEPTH) LOGGER.atWarning().log("[ability7] hooks nested deeper than %d; growing the context pool", NEST_DEPTH);
            pool = Arrays.copyOf(pool, Math.min(MAX_DEPTH, pool.length * 2));
        }
        EffectContext ctx = pool[depth];
        if (ctx == null) pool[depth] = ctx = new EffectContext(this);
        depth++;
        return ctx;
    }

    public void release(EffectContext ctx)
    {
        ctx.clear();
        depth--;
    }

    /** Hands the flush what has been written and gives writers an empty buffer. */
    Sinks swapSinks()
    {
        Sinks full = sinks;
        sinks = draining;
        draining = full;
        return full;
    }

    public void send(Ref<EntityStore> target, Ref<EntityStore> sender, int eventId)
    {
        if (evCount == evTarget.length)
        {
            int n = evCount * 2;
            evTarget = Arrays.copyOf(evTarget, n);
            evSender = Arrays.copyOf(evSender, n);
            evId = Arrays.copyOf(evId, n);
        }
        evTarget[evCount] = target;
        evSender[evCount] = sender;
        evId[evCount] = eventId;
        evCount++;
    }

    /** Whether another context can be had: progression nests hooks (a level-up's hook granting experience) and must stop short. */
    public boolean canNest() {
        return depth < NEST_DEPTH - 1;
    }

    // ---- ability sets created this tick through a command buffer, not in the store yet ----
    private final Int2ObjectOpenHashMap<Pending> pendingSets = new Int2ObjectOpenHashMap<>();

    private record Pending(Ref<EntityStore> ref, AbilitySet set, long tick) {}

    /**
     * The set queued for {@code ref} this tick, so a second writer in the same tick mutates the same
     * instance instead of queueing a second one (whose flush would discard the first's writes).
     */
    @Nullable
    public AbilitySet pendingSet(Ref<EntityStore> ref, long now)
    {
        Pending p = pendingSets.get(ref.getIndex());
        if (p == null) return null;
        if (p.tick() != now || p.ref() != ref)
        {
            pendingSets.remove(ref.getIndex());
            return null;
        }
        return p.set();
    }

    public void pendingSet(Ref<EntityStore> ref, AbilitySet set, long now)
    {
        if (pendingSets.size() > 64) pendingSets.values().removeIf(p -> p.tick() != now);
        pendingSets.put(ref.getIndex(), new Pending(ref, set, now));
    }

    // ---- invulnerability we granted, by entity index: the ref and the tick it runs out ----
    // Entity indices are reused, so every read checks the entry is still for the same ref.
    private final Int2ObjectOpenHashMap<Window> invulnerable = new Int2ObjectOpenHashMap<>();

    private record Window(Ref<EntityStore> ref, long until) {}

    boolean ownsInvulnerability(Ref<EntityStore> ref)
    {
        Window w = invulnerable.get(ref.getIndex());
        return w != null && w.ref() == ref;
    }

    /** A longer window wins; a shorter one never cuts a running one short. One left by an earlier entity at the index is replaced. */
    void invulnerableUntil(Ref<EntityStore> ref, long tick)
    {
        Window w = invulnerable.get(ref.getIndex());
        if (w == null || w.ref() != ref || tick > w.until()) invulnerable.put(ref.getIndex(), new Window(ref, tick));
    }

    void expireInvulnerability(long now, java.util.function.Consumer<Ref<EntityStore>> remove)
    {
        if (invulnerable.isEmpty()) return;
        var it = invulnerable.values().iterator();
        while (it.hasNext())
        {
            Window w = it.next();
            if (!w.ref().isValid()) it.remove();
            else if (w.until() <= now)
            {
                remove.accept(w.ref());
                it.remove();
            }
        }
    }

    // ---- the last clip played on an entity's slot, so a repeat restarts and a clear only clears its own ----
    private final Long2ObjectOpenHashMap<Played> played = new Long2ObjectOpenHashMap<>();
    private long playToken;
    /** Past this many entries, the ones whose entity is gone are dropped (a clip nobody cleared stays otherwise). */
    private static final int PLAYED_PRUNE_AT = 256;

    private record Played(Ref<EntityStore> ref, String clip, long token) {}

    /** The entry at {@code key} if it is still {@code ref}'s; an earlier entity's at a reused index is dropped. */
    @Nullable
    private Played playedBy(Ref<EntityStore> ref, long key)
    {
        Played last = played.get(key);
        if (last == null || last.ref() == ref) return last;
        played.remove(key);
        return null;
    }

    private static long animKey(Ref<EntityStore> ref, com.hypixel.hytale.protocol.AnimationSlot slot) {
        return ((long) ref.getIndex() << 8) | slot.ordinal();
    }

    /**
     * Plays a clip and returns its token. The client ignores a replay of the clip already showing, so
     * only a REPEAT empties the slot first; stopping before a different clip makes the swap stutter.
     */
    public long played(Ref<EntityStore> ref, com.hypixel.hytale.protocol.AnimationSlot slot, String clip, @Nullable String set,
                       com.hypixel.hytale.component.ComponentAccessor<EntityStore> access)
    {
        long key = animKey(ref, slot);
        Played last = playedBy(ref, key);
        if (last != null && last.clip().equals(clip)) com.hypixel.hytale.server.core.entity.AnimationUtils.stopAnimation(ref, slot, true, access);
        if (set != null) com.hypixel.hytale.server.core.entity.AnimationUtils.playAnimation(ref, slot, set, clip, true, access);
        else com.hypixel.hytale.server.core.entity.AnimationUtils.playAnimation(ref, slot, clip, true, access);
        long token = ++playToken;
        if (played.size() >= PLAYED_PRUNE_AT) played.values().removeIf(p -> !p.ref().isValid());
        played.put(key, new Played(ref, clip, token));
        return token;
    }

    /** Stops the slot only if {@code token} is still the last thing played there. */
    public void clearIfLatest(Ref<EntityStore> ref, com.hypixel.hytale.protocol.AnimationSlot slot, long token,
                              com.hypixel.hytale.component.ComponentAccessor<EntityStore> access)
    {
        long key = animKey(ref, slot);
        Played last = playedBy(ref, key);
        if (last == null || last.token() != token) return;
        played.remove(key);
        if (ref.isValid()) com.hypixel.hytale.server.core.entity.AnimationUtils.stopAnimation(ref, slot, true, access);
    }

    // ---- presentation scheduled for later (an animation's clear), run at the flush ----
    private final java.util.List<Scheduled> scheduled = new java.util.ArrayList<>();

    private record Scheduled(long tick, java.util.function.Consumer<com.hypixel.hytale.component.Store<EntityStore>> task) {}

    public void schedule(long tick, java.util.function.Consumer<com.hypixel.hytale.component.Store<EntityStore>> task) {
        scheduled.add(new Scheduled(tick, task));
    }

    void runDue(com.hypixel.hytale.component.Store<EntityStore> store, long now)
    {
        for (int i = 0; i < scheduled.size(); i++)
        {
            Scheduled s = scheduled.get(i);
            if (s.tick() > now) continue;
            scheduled.remove(i--);
            s.task().accept(store);
        }
    }

    /** Projectile bodies wait for their owner's tick, which has the command buffer the engine wants. */
    public final java.util.List<PendingProjectile> pendingProjectiles = new java.util.ArrayList<>();

    public record PendingProjectile(int entityIndex, me.antir.abilityframework.builtin.ability7.component.Owned owned,
                                    org.joml.Vector3d pos, org.joml.Vector3d dir) {}

    @Override
    public Resource<EntityStore> clone() {
        return new A7World();
    }
}
