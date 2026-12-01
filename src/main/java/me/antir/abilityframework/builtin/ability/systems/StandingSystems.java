package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.data.unknown.UnknownComponents;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.HolderSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.StandingWork;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.keys.Keys;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.standing.PulseDefs;
import me.antir.abilityframework.builtin.ability.data.standing.PulseRow;
import me.antir.abilityframework.builtin.ability.data.standing.TaskDefs;
import me.antir.abilityframework.builtin.ability.data.standing.TaskRow;
import org.bson.BsonDocument;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Works every {@link StandingWork} row: beats pulses (stances, regens, drains) and works tasks
 * (construction, forging, ritual, cure). Every body runs in a fresh context on the owner's copy of the
 * ability. Ordered after the cast systems so a cast the player just asked for is not refused by an
 * upkeep that happened to spend first.
 *
 * <ul>
 * <li>A pulse stores the absolute tick its next beat is due, so an idle row costs one compare.</li>
 * <li>A task's head accumulates elapsed seconds and owns three moments: start, complete, cancel.
 *     The row's carry is restored into each.</li>
 * </ul>
 */
public final class StandingSystems
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private StandingSystems() {}

    public static void register(@Nonnull ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new Tick());
        entityRegistry.registerSystem(new MigrateLegacy());
    }

    public static final class Tick extends EntityTickingSystem<EntityStore>
    {
        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemDependency<>(Order.AFTER, AbilitySystems.Cast.class));
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(StandingWork.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            StandingWork work = chunk.getComponent(entityIdx, StandingWork.getComponentType());
            if (work == null || work.isEmpty()) return;

            long tick = store.getExternalData().getWorld().getTick();
            int tps = store.getExternalData().getWorld().getTps();
            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);

            if (!work.pulses().isEmpty()) beatPulses(commandBuffer, self, work, tick, tps);
            if (!work.tasks().isEmpty()) workTasks(commandBuffer, self, work, deltaTime, tick, tps);

            // tryRemove: a queued removal is invisible to this read.
            if (work.isEmpty()) commandBuffer.tryRemoveComponent(self, StandingWork.getComponentType());
        }
    }

    // ======================== PULSES ========================
    private static void beatPulses(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                   StandingWork work, long tick, int tps)
    {
        List<PulseRow> pulses = work.pulses();

        // Downward, so a pulse a beat installs is not beaten on the tick it was installed.
        for (int i = pulses.size() - 1; i >= 0; i--)
        {
            // A beat's body may have stopped several pulses.
            if (i >= pulses.size()) continue;

            PulseRow row = pulses.get(i);
            // A restored row carries seconds; this is the first moment there is a tick to convert them.
            row.restoreClock(tick, tps);
            if (tick < row.nextTick()) continue;
            if (!beat(commandBuffer, self, row, tick, tps)) work.removePulse(row);
        }

        for (PulseRow row : pulses) row.stampClock(tick, tps);
    }

    /** Runs one beat; returns whether the pulse survives it. */
    private static boolean beat(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self, PulseRow row,
                                long tick, int tps)
    {
        int interval = row.intervalTicks();
        row.setNextTick(tick + interval);

        PulseDefs.PulseDef def = PulseDefs.of(row.key());
        Program program = programOf(commandBuffer, self, row.abilityId(), row.moveName());
        // Ability deleted, renamed or failed to compile: drop silently rather than bill for it.
        if (def == null || program == null || program.isEmpty()) return false;

        AbilityContext ctx = AbilitySystems.contextOn(commandBuffer, self, program, row.level(), tick, tps);

        // One beat's length, so per-second rates hold whatever interval was authored.
        ctx.setPulseSeconds(interval / (float) Math.max(1, tps));
        if (def.body().run(ctx)) return true;

        // The body stopped (unpaid cost, refused guard): clear the flow so OnStop can run.
        ctx.flow = AbilityContext.RUN;
        def.onStop().run(ctx);
        return false;
    }

    // ======================== TASKS ========================
    /**
     * One head per key per tick: the first row of a key in arrival order is worked. A row shifted into
     * the head by a drop waits until next tick rather than being charged now.
     */
    private static void workTasks(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                  StandingWork work, float deltaTime, long tick, int tps)
    {
        List<TaskRow> tasks = work.tasks();
        Set<String> heads = new HashSet<>(4);
        for (int i = 0; i < tasks.size(); )
        {
            TaskRow row = tasks.get(i);
            if (!heads.add(row.key()))
            {
                i++;
                continue;
            }

            if (!workHead(commandBuffer, self, row, deltaTime, tick, tps) || !work.removeTask(row)) i++;
        }
    }

    /**
     * Moves one head along by a tick.
     *
     * @return whether the row is finished with: landed, refused, or orphaned
     */
    private static boolean workHead(ComponentAccessor<EntityStore> access, Ref<EntityStore> owner,
                                    TaskRow row, float deltaTime, long tick, int tps)
    {
        TaskDefs.TaskDef def = TaskDefs.of(row.key());
        Program program = programOf(access, owner, row.abilityId(), row.moveName());

        // Ability deleted, renamed or failed to compile: drop the row silently.
        if (def == null || program == null || program.isEmpty()) return true;

        if (!row.started()) return !begin(access, owner, row, def, program, tick, tps);

        if (!row.advance(deltaTime)) return false;

        def.onComplete().run(contextFor(access, owner, row, program, tick, tps));
        return true;
    }

    /**
     * A fresh execution with the row's carry restored, then its clock, so a body can read
     * {@code $Construct.Item} and {@code $Task.Progress}.
     */
    private static AbilityContext contextFor(ComponentAccessor<EntityStore> access, Ref<EntityStore> owner,
                                             TaskRow row, Program program, long tick, int tps)
    {
        AbilityContext ctx = AbilitySystems.contextOn(access, owner, program, row.level(), tick, tps);
        row.restore(ctx);

        // Unconditional: a key the ability never declares has no slot, so the write is dropped.
        ctx.set(Keys.TASK_PROGRESS, row.progress());
        ctx.set(Keys.TASK_ELAPSED, row.elapsed());
        ctx.set(Keys.TASK_SECONDS, row.seconds());
        return ctx;
    }

    /**
     * Charges a row and sets it running. The start tick does not also advance it, so a short job never
     * runs its price and payout back to back.
     *
     * @return whether the row survived its start
     */
    private static boolean begin(ComponentAccessor<EntityStore> access, Ref<EntityStore> owner,
                                 TaskRow row, TaskDefs.TaskDef def, Program program, long tick, int tps)
    {
        AbilityContext ctx = contextFor(access, owner, row, program, tick, tps);

        if (!def.onStart().run(ctx))
        {
            // The start stopped (unpaid price, refused guard): clear the flow so OnFail can run.
            ctx.flow = AbilityContext.RUN;
            def.onFail().run(ctx);
            return false;
        }

        row.start();

        // After the start, since a start may re-resolve what the job is worth.
        if (def.reclock() && def.seconds() != null) row.reclock(def.seconds().get(ctx));
        return true;
    }

    /**
     * Takes task rows away and runs each one's {@code OnCancel} with its own carry, so a refund matches
     * what that row actually paid (a row that never started carries no charge).
     *
     * @param at the position within the key's queue, or negative for all of them
     * @return how many rows were taken
     */
    public static int cancel(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> owner,
                             @Nullable StandingWork work, @Nullable String key, int at, long tick, int tps)
    {
        if (work == null || key == null) return 0;

        List<TaskRow> taken;
        if (at < 0) taken = work.take(key);
        else
        {
            TaskRow one = work.takeAt(key, at);
            taken = one != null ? List.of(one) : List.of();
        }

        for (TaskRow row : taken)
        {
            TaskDefs.TaskDef def = TaskDefs.of(row.key());
            if (def == null || def.onCancel().isEmpty()) continue;

            Program program = programOf(access, owner, row.abilityId(), row.moveName());
            if (program == null || program.isEmpty()) continue;

            def.onCancel().run(contextFor(access, owner, row, program, tick, tps));
        }
        return taken.size();
    }

    // ======================== SHARED ========================
    /**
     * The program a row's body was compiled into, or null when nothing answers to that name now.
     * By move name, resolved per run (a saved index would silently shift), against the owner's
     * (modded) copy.
     */
    @Nullable
    private static Program programOf(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                                     @Nullable String abilityId, @Nullable String moveName)
    {
        ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, owner, abilityId);
        if (compiled == null) return null;

        // An empty name means move 0, the top-level Execute.
        if (moveName == null || moveName.isEmpty()) return compiled.move(0);

        String[] names = compiled.moveNames();
        for (int i = 0; i < names.length; i++)
        {
            if (moveName.equals(names[i])) return compiled.move(i);
        }
        return null;
    }

    // ======================== LEGACY SAVES ========================
    /**
     * Folds the pre-StandingWork components ({@code StandingPulses}, {@code StandingTasks}) into
     * {@link StandingWork} as an entity loads. Their ids are no longer registered, so the engine keeps
     * them as raw documents in {@link UnknownComponents}; this is the same upgrade the engine does for
     * its own renamed components. Safe to delete once no save predates 29-09-2026.
     */
    public static final class MigrateLegacy extends HolderSystem<EntityStore>
    {
        private static final String LEGACY_PULSES = "StandingPulses";
        private static final String LEGACY_TASKS = "StandingTasks";

        @Override
        public Query<EntityStore> getQuery() {
            return EntityStore.REGISTRY.getUnknownComponentType();
        }

        @Override
        public void onEntityAdd(@Nonnull Holder<EntityStore> holder, @Nonnull AddReason reason,
                                @Nonnull Store<EntityStore> store)
        {
            UnknownComponents<EntityStore> unknown = holder.getComponent(EntityStore.REGISTRY.getUnknownComponentType());
            if (unknown == null) return;

            Map<String, BsonDocument> documents = unknown.getUnknownComponents();
            BsonDocument pulses = documents.remove(LEGACY_PULSES);
            BsonDocument tasks = documents.remove(LEGACY_TASKS);
            if (pulses == null && tasks == null) return;

            StandingWork work = holder.getComponent(StandingWork.getComponentType());
            if (work == null)
            {
                work = new StandingWork();
                holder.putComponent(StandingWork.getComponentType(), work);
            }

            ExtraInfo extraInfo = ExtraInfo.THREAD_LOCAL.get();
            if (pulses != null)
            {
                LegacyPulses legacy = LegacyPulses.CODEC.decode(pulses, extraInfo);
                if (legacy != null) legacy.into(work);
            }
            if (tasks != null)
            {
                LegacyTasks legacy = LegacyTasks.CODEC.decode(tasks, extraInfo);
                if (legacy != null && legacy.rows != null)
                {
                    for (TaskRow row : legacy.rows)
                    {
                        if (row != null && !row.key().isEmpty()) work.enqueue(row);
                    }
                }
            }
            extraInfo.getValidationResults().logOrThrowValidatorExceptions(LOGGER);
        }

        @Override
        public void onEntityRemoved(@Nonnull Holder<EntityStore> holder, @Nonnull RemoveReason reason,
                                    @Nonnull Store<EntityStore> store) {}
    }

    /** {@code StandingPulses} as it was saved: parallel columns, one index per pulse. */
    private static final class LegacyPulses
    {
        static final BuilderCodec<LegacyPulses> CODEC = BuilderCodec.builder(LegacyPulses.class, LegacyPulses::new)
            .append(new KeyedCodec<>("Keys", Codec.STRING_ARRAY), (p, v) -> p.keys = v, p -> p.keys).add()
            .append(new KeyedCodec<>("Abilities", Codec.STRING_ARRAY), (p, v) -> p.abilities = v, p -> p.abilities).add()
            .append(new KeyedCodec<>("Moves", Codec.STRING_ARRAY), (p, v) -> p.moves = v, p -> p.moves).add()
            .append(new KeyedCodec<>("Intervals", Codec.INT_ARRAY), (p, v) -> p.intervals = v, p -> p.intervals).add()
            .append(new KeyedCodec<>("Levels", Codec.INT_ARRAY), (p, v) -> p.levels = v, p -> p.levels).add()
            .append(new KeyedCodec<>("Pending", Codec.FLOAT_ARRAY), (p, v) -> p.pending = v, p -> p.pending).add()
            .build();

        String[] keys;
        String[] abilities;
        String[] moves;
        int[] intervals;
        int[] levels;
        float[] pending;

        /** Row count is the shortest column, as the old decoder had it, so a corrupt document cannot overrun. */
        void into(StandingWork work)
        {
            if (this.keys == null || this.abilities == null || this.moves == null
                || this.intervals == null || this.levels == null) return;

            int count = Math.min(this.keys.length, Math.min(this.abilities.length,
                Math.min(this.moves.length, Math.min(this.intervals.length, this.levels.length))));
            for (int i = 0; i < count; i++)
            {
                if (this.keys[i] == null || this.keys[i].isEmpty() || work.pulse(this.keys[i]) != null) continue;

                float seconds = this.pending != null && i < this.pending.length ? this.pending[i] : 0.0f;
                work.pulses().add(PulseRow.restored(this.keys[i],
                    this.abilities[i] != null ? this.abilities[i] : "",
                    this.moves[i] != null ? this.moves[i] : "",
                    this.intervals[i], this.levels[i], seconds));
            }
        }
    }

    /** {@code StandingTasks} as it was saved; the row shape is unchanged. */
    private static final class LegacyTasks
    {
        static final BuilderCodec<LegacyTasks> CODEC = BuilderCodec.builder(LegacyTasks.class, LegacyTasks::new)
            .append(new KeyedCodec<>("Rows", new ArrayCodec<>(TaskRow.CODEC, TaskRow[]::new)),
                (t, v) -> t.rows = v, t -> t.rows).add()
            .build();

        TaskRow[] rows;
    }
}
