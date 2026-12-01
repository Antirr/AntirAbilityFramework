package me.antir.abilityframework.builtin.ability.builtin.witness;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability.builtin.witness.components.AbilityWitness;
import me.antir.abilityframework.builtin.ability.builtin.witness.data.WitnessRule;
import me.antir.abilityframework.builtin.ability.builtin.witness.systems.WitnessSystems;
import me.antir.abilityframework.builtin.ability.builtin.witness.data.WitnessSource;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.data.Tags;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.UUID;

/**
 * Static registry of witness rules, and the entry point for sightings.
 *
 * <ul>
 * <li>Damage and effect sightings are reported by the host:
 *     {@code Witnessing.sighted(store, commandBuffer, victim, abilityId, WitnessSource.DAMAGE, casterUuid)}.
 *     Unwatched abilities return after one array load, so call it unguarded.</li>
 * <li>Carried-component sightings report themselves: a rule declaring
 *     {@code WitnessRule.whileCarrying(type)} installs a {@code WitnessSystems.PresenceFeed}.</li>
 * </ul>
 */
public final class Witnessing
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /**
     * The host's payout for a met requirement. Fired inside a system tick: mutate components freely,
     * but defer structural adds/removes through {@code commands}.
     */
    @FunctionalInterface
    public interface Completion
    {
        Completion NONE = (store, commands, observer, rule) -> {};

        void completed(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands, @Nonnull Ref<EntityStore> observer, @Nonnull WitnessRule rule);
    }

    /**
     * A study crossing one of its rule's {@code reportEvery} bands. Fired from the observer's own
     * tick (or the sighting that moved it), with the same mutation rules as {@link Completion}.
     */
    @FunctionalInterface
    public interface Progress
    {
        /** @param percent the band just reached, a multiple of the rule's report step below 100 */
        void progressed(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands, @Nonnull Ref<EntityStore> observer, @Nonnull WitnessRule rule, int percent);
    }

    public static final WitnessRule[] NO_RULES = new WitnessRule[0];

    private static final int[] NO_ROWS = new int[0];

    private static final Object2ObjectMap<String, WitnessRule> BY_NAME = new Object2ObjectOpenHashMap<>();

    /**
     * Ability rows per rule name, the source {@link #rebuild} works from. Separate from the rule
     * because a tagged rule's rows change with each ability compile.
     */
    private static final Object2ObjectMap<String, int[]> INSTALLED = new Object2ObjectOpenHashMap<>();

    /** Hot-path snapshot by ability id; replaced wholesale, never written through. */
    private static volatile WitnessRule[][] byAbility = new WitnessRule[0][];

    private static volatile Completion[] listeners = new Completion[0];

    private static volatile Progress[] progressListeners = new Progress[0];

    /** One presence feed per component type, shared by every rule naming it. Setup-time only. */
    private static final Object2ObjectMap<ComponentType<EntityStore, ?>, WitnessSystems.PresenceFeed<?>> FEEDS =
        new Object2ObjectOpenHashMap<>();

    private Witnessing() {}

    // ======================== REGISTRATION ========================
    /**
     * Registers a rule, once the ability ids it names are interned. Re-registering a name replaces
     * the rule; studies running against the old instance keep it until they finish or lapse.
     */
    public static synchronized void register(@Nonnull WitnessRule rule)
    {
        int[] rows = rowsFor(rule);

        // Dead only with no rows AND no presence feed. A tagged rule may precede the ability
        // compile; refresh() fills its rows in.
        if (rows.length == 0 && rule.presenceType() == null && !rule.isTagged())
        {
            LOGGER.atWarning().log("witness rule '%s' names ability id %d and can never be sighted;"
                + " skipping it", rule.name(), rule.abilityId());
            return;
        }

        WitnessRule previous = BY_NAME.put(rule.name(), rule);
        // Keyed by name, so a repointed rule stops sighting its old rows.
        install(rule.name(), rows);
        rebuild();

        installFeed(rule, previous);
    }

    /**
     * Re-resolves every tagged rule against the current ability table. Called at the end of each
     * ability compile, since registration order vs. compile is unknown and reloads move tags and
     * indices. Rules naming an ability directly are the caller's to keep current.
     */
    public static synchronized void refresh()
    {
        boolean moved = false;
        for (WitnessRule rule : BY_NAME.values())
        {
            if (!rule.isTagged()) continue;

            int[] rows = rowsFor(rule);
            int[] held = INSTALLED.get(rule.name());
            if (Arrays.equals(held == null ? NO_ROWS : held, rows)) continue;

            install(rule.name(), rows);
            moved = true;
        }
        if (moved) rebuild();
    }

    private static void install(String name, int[] rows)
    {
        if (rows.length == 0) INSTALLED.remove(name);
        else INSTALLED.put(name, rows);
    }

    /**
     * The ability rows a rule installs on: the one it named, or every compiled ability carrying all
     * its tags. Resolved at registration so {@link #rulesFor} stays one array load.
     */
    private static int[] rowsFor(@Nonnull WitnessRule rule)
    {
        if (!rule.isTagged())
            return rule.abilityId() >= 0 ? new int[] { rule.abilityId() } : NO_ROWS;

        Tags filter = rule.tags();

        // An ALL filter can only match inside its smallest tag bucket.
        String[] candidates = null;
        for (IntIterator it = filter.indexes().iterator(); it.hasNext(); )
        {
            String[] bucket = ProgramRegistry.idsWithTag(it.nextInt());
            if (candidates == null || bucket.length < candidates.length) candidates = bucket;
            if (bucket.length == 0) break;
        }
        if (candidates == null || candidates.length == 0) return NO_ROWS;

        int[] found = new int[candidates.length];
        int count = 0;
        for (String abilityId : candidates)
        {
            ProgramRegistry.Compiled compiled = ProgramRegistry.of(abilityId);
            if (compiled == null || compiled.abilityIndex() < 0) continue;
            if (!filter.containedBy(compiled.tags())) continue;
            found[count++] = compiled.abilityIndex();
        }
        return count == found.length ? found : Arrays.copyOf(found, count);
    }

    /** Rebuilds the by-ability snapshot from the name table and publishes it in one swap. */
    private static void rebuild()
    {
        int widest = -1;
        for (int[] rows : INSTALLED.values())
        {
            for (int abilityId : rows)
            {
                if (abilityId > widest) widest = abilityId;
            }
        }

        WitnessRule[][] built = new WitnessRule[widest + 1][];
        Arrays.fill(built, NO_RULES);

        for (Object2ObjectMap.Entry<String, int[]> entry : INSTALLED.object2ObjectEntrySet())
        {
            WitnessRule rule = BY_NAME.get(entry.getKey());
            if (rule == null) continue;

            for (int abilityId : entry.getValue())
            {
                WitnessRule[] existing = built[abilityId];
                WitnessRule[] appended = Arrays.copyOf(existing, existing.length + 1);
                appended[existing.length] = rule;
                built[abilityId] = appended;
            }
        }
        byAbility = built;
    }

    /**
     * Wires the rule's presence feed, if any. One feed per component type (a second would report a
     * carrier twice a tick); a re-registered name replaces its entry rather than appending.
     */
    private static void installFeed(@Nonnull WitnessRule rule, @Nullable WitnessRule previous)
    {
        ComponentType<EntityStore, ?> presenceType = rule.presenceType();
        if (presenceType == null)
        {
            if (previous != null && previous.presenceType() != null) detachFeed(previous);
            return;
        }

        if (previous != null && previous.presenceType() != null && previous.presenceType() != presenceType) detachFeed(previous);

        WitnessSystems.PresenceFeed<?> feed = FEEDS.get(presenceType);
        if (feed == null)
        {
            WitnessModule module = WitnessModule.get();
            if (module == null)
            {
                LOGGER.atWarning().log("witness rule '%s' declares a presence feed but the witness"
                    + " module is not up yet; register it from your plugin's setup", rule.name());
                return;
            }
            feed = WitnessSystems.installPresenceFeed(module.getEntityStoreRegistry(), presenceType);
            FEEDS.put(presenceType, feed);
        }

        if (!feed.replace(rule)) feed.add(rule);
    }

    private static void detachFeed(@Nonnull WitnessRule previous)
    {
        WitnessSystems.PresenceFeed<?> feed = FEEDS.get(previous.presenceType());
        if (feed != null) feed.remove(previous.name());
    }

    /** Registers a listener fired on every completion, after the rule's own handler. */
    public static synchronized void listen(@Nonnull Completion listener)
    {
        Completion[] appended = Arrays.copyOf(listeners, listeners.length + 1);
        appended[listeners.length] = listener;
        listeners = appended;
    }

    /** Registers a listener fired when any rule with {@code reportEvery} crosses a band. */
    public static synchronized void listenProgress(@Nonnull Progress listener)
    {
        Progress[] appended = Arrays.copyOf(progressListeners, progressListeners.length + 1);
        appended[progressListeners.length] = listener;
        progressListeners = appended;
    }

    @Nullable
    public static synchronized WitnessRule byName(@Nullable String name) {
        return name == null ? null : BY_NAME.get(name);
    }

    @Nonnull
    public static WitnessRule[] rulesFor(int abilityId)
    {
        WitnessRule[][] snapshot = byAbility;
        return abilityId >= 0 && abilityId < snapshot.length ? snapshot[abilityId] : NO_RULES;
    }

    // ======================== SIGHTING ========================
    /**
     * Reports that an ability reached {@code observer}, opening or refreshing every study whose rule
     * accepts this source.
     *
     * @param caster may be null; only a {@link WitnessRule#perCaster()} rule reads it
     */
    public static void sighted(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands, @Nonnull Ref<EntityStore> observer,
                               int abilityId, @Nonnull WitnessSource source, @Nullable UUID caster)
    {
        for (WitnessRule rule : rulesFor(abilityId))
            sightedFor(store, commands, observer, rule, source, caster);
    }

    /** Reports a sighting against one known rule, skipping the by-ability lookup (for presence feeds). */
    public static void sightedFor(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands, @Nonnull Ref<EntityStore> observer,
                                  @Nonnull WitnessRule rule, @Nonnull WitnessSource source, @Nullable UUID caster)
    {
        if (!rule.accepts(source) || !observer.isValid()) return;

        long tick = store.getExternalData().getWorld().getTick();
        AbilityWitness witness = ensure(store, commands, observer, tick);
        if (witness.isComplete(rule)) return;

        witness.sight(store, commands, observer, rule, caster, tick);
    }

    // ======================== COMPLETION ========================
    /**
     * Fires a rule's handler and then every listener. Throwing handlers are logged and skipped; the
     * requirement is already recorded as met.
     */
    public static void fire(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands,
                     @Nonnull Ref<EntityStore> observer, @Nonnull WitnessRule rule)
    {
        try
        {
            rule.completion().completed(store, commands, observer, rule);
        }
        catch (RuntimeException e)
        {
            LOGGER.atWarning().withCause(e).log("witness rule '%s' completion threw; skipping it", rule.name());
        }

        for (Completion listener : listeners)
        {
            try
            {
                listener.completed(store, commands, observer, rule);
            }
            catch (RuntimeException e)
            {
                LOGGER.atWarning().withCause(e).log("witness listener threw for rule '%s'; skipping it", rule.name());
            }
        }
    }

    /** Fires every progress listener for one band crossed. Throwing listeners are logged and skipped. */
    public static void reportProgress(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands,
                                      @Nonnull Ref<EntityStore> observer, @Nonnull WitnessRule rule, int percent)
    {
        for (Progress listener : progressListeners)
        {
            try
            {
                listener.progressed(store, commands, observer, rule, percent);
            }
            catch (RuntimeException e)
            {
                LOGGER.atWarning().withCause(e).log("witness progress listener threw for rule '%s'; skipping it", rule.name());
            }
        }
    }

    // ======================== PENDING ATTACH ========================
    /**
     * The observer's witness component, attaching one when it has none.
     *
     * <ul>
     * <li>Not {@code ensureAndGetComponent}: it is blind to adds queued this tick, so two sightings
     *     in one tick would both queue an add and the second flush throws. A per-thread, tick-scoped
     *     registry hands every later sighting the same pending instance.</li>
     * <li>{@code putComponent}, not {@code addComponent}, so a foreign queued attach clobbers
     *     instead of crashing.</li>
     * </ul>
     */
    @Nonnull
    private static AbilityWitness ensure(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands, @Nonnull Ref<EntityStore> observer, long tick)
    {
        AbilityWitness committed = store.getComponent(observer, AbilityWitness.getComponentType());
        if (committed != null) return committed;

        Pending pending = PENDING.get();
        pending.rollTo(tick);

        AbilityWitness queued = pending.byIndex.get(observer.getIndex());
        if (queued != null) return queued;

        AbilityWitness fresh = new AbilityWitness();
        pending.byIndex.put(observer.getIndex(), fresh);
        commands.putComponent(observer, AbilityWitness.getComponentType(), fresh);
        return fresh;
    }

    /** Per-world-thread dedup of this tick's attaches, keyed by entity index (stable within a tick). */
    private static final ThreadLocal<Pending> PENDING = ThreadLocal.withInitial(Pending::new);

    private static final class Pending
    {
        private final Int2ObjectMap<AbilityWitness> byIndex = new Int2ObjectOpenHashMap<>();
        private long tick = Long.MIN_VALUE;

        /** Drops last tick's entries, which have been flushed. */
        void rollTo(long now)
        {
            if (this.tick == now) return;
            this.tick = now;
            this.byIndex.clear();
        }
    }
}
