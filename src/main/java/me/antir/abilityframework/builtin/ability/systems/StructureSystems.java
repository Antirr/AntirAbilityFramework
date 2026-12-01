package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Structure;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.world.BlockLedger;
import me.antir.abilityframework.builtin.ability.data.world.BlockPlan;
import me.antir.abilityframework.builtin.ability.data.world.Fluids;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Decoration;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Figure;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Layers;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Schedule;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Orientation;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureDefinition;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Writes a {@link Structure} into the world a slice at a time, and gives the world back. Paced because
 * a dome is tens of thousands of writes (one tick would stall the world thread and send one huge chunk
 * update), and pacing is also what makes a dome visibly form.
 */
public final class StructureSystems
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final ComponentType<EntityStore, Structure> STRUCTURE_TYPE = Structure.getComponentType();
    private static final ComponentType<EntityStore, ConstructEntity> CONSTRUCT_TYPE = ConstructEntity.getComponentType();

    /** Positions tested per tick when nothing paced the build: {@code BuildSeconds: 0} means fast, not a stall. */
    private static final int MAX_PER_TICK = 24_000;

    private StructureSystems() {}

    /**
     * Whatever else carries a structure (an ability7 owned entity): whether the entity has ended and only stays
     * for its collapse, so the last tick of that collapse removes it.
     */
    @FunctionalInterface
    public interface Carrier
    {
        boolean ended(ArchetypeChunk<EntityStore> chunk, int entityIdx);
    }

    private static final java.util.List<Carrier> CARRIERS = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void carrier(Carrier carrier) {
        CARRIERS.add(carrier);
    }

    private static boolean carrierEnded(ArchetypeChunk<EntityStore> chunk, int entityIdx)
    {
        for (Carrier c : CARRIERS)
        {
            if (c.ended(chunk, entityIdx)) return true;
        }
        return false;
    }

    /** Advances whichever phase a structure is in. */
    public static final class Tick extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(STRUCTURE_TYPE, TransformComponent.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Structure structure = chunk.getComponent(entityIdx, STRUCTURE_TYPE);
            if (structure == null || structure.phase == Structure.DONE) return;

            StructureDefinition definition = structure.definition();
            if (definition == null) return;

            World world = store.getExternalData().getWorld();

            // A claiming structure's positions are protected (BlockClaims). Re-asserted here, not at
            // spawn, because a structure also arrives off disk; idempotent once in force.
            if (definition.claims()) structure.ledger.claimInto(world);

            // The first tick after a load decides whether this structure gets to keep standing.
            if (structure.loaded)
            {
                structure.loaded = false;

                if (structure.phase == Structure.RAZING)
                {
                    // Came back mid-raze. The walk restarts (idempotent: each position is tested
                    // against what the figure wrote), but the pacing did not survive the save.
                    beginRaze(structure, definition, world.getTps());
                    retire(chunk, entityIdx);
                }
                else if (structure.phase == Structure.CLEARING)
                {
                    // Came back mid-collapse, i.e. at its start (a decoded ledger's cursor is zero).
                    // Pacing and order are computed, not saved, so recompute both.
                    structure.clearPerTick =
                        rowsPerTick(structure.ledger.rows(), structure.clearSeconds, world.getTps());
                    orderCollapse(structure, definition);
                    retire(chunk, entityIdx);
                }
                else if (!kept(structure, definition))
                {
                    // A ledger that fit gives the terrain back; one too large to save (past
                    // MAX_SAVED_ROWS) is empty, so clear what was written instead, or the dome would
                    // stand for ever.
                    if (structure.ledger.isEmpty()) beginRaze(structure, definition, world.getTps());
                    else beginClear(structure, definition, world.getTps());

                    retire(chunk, entityIdx);
                }
            }

            if (structure.phase == Structure.HELD)
            {
                // A standing structure with a plan may still owe re-plan work (rewrites and hand-backs),
                // paced here rather than by whoever laid the plan.
                if (structure.plan != null) settle(world, structure, definition);
                return;
            }

            // The centre is taken once: the blocks are in the world, and a moving construct must not
            // smear its dome.
            if (!structure.anchored)
            {
                TransformComponent transform = chunk.getComponent(entityIdx, TransformComponent.getComponentType());
                if (transform == null) return;

                Vector3d at = new Vector3d(transform.getPosition());
                structure.centreX = (int) Math.floor(at.x);
                structure.centreY = (int) Math.floor(at.y);
                structure.centreZ = (int) Math.floor(at.z);
                structure.anchored = true;
            }

            if (structure.phase == Structure.BUILDING)
            {
                build(world, structure, definition);
                return;
            }

            if (structure.phase == Structure.RAZING) raze(world, structure, definition);
            else clear(world, structure, definition);

            if (structure.phase != Structure.DONE) return;

            // Finished coming down: drop the claim registry entry (rows were released as they went).
            structure.ledger.unclaim();

            // The construct deferred its removal until now; only remove it if it actually ended.
            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);
            ConstructEntity construct = chunk.getComponent(entityIdx, CONSTRUCT_TYPE);
            if (construct != null && construct.ended || carrierEnded(chunk, entityIdx))
                commandBuffer.tryRemoveEntity(self, RemoveReason.REMOVE);
        }

        /**
         * Tests up to a slice of positions, writing the ones that belong to the current figure. The
         * budget counts positions tested, not written, since a shell is a thin band in a large box.
         */
        private static void build(World world, Structure structure, StructureDefinition definition)
        {
            Drains drains = new Drains();
            // Writes are batched per chunk; the per-position decisions stay where they are.
            Blocks.Batch batch = new Blocks.Batch();
            Fluids.Probe probe = new Fluids.Probe();
            try
            {
                if (structure.plan != null) buildPlan(world, structure, definition, drains, batch, probe);
                else build(world, structure, definition, drains, batch, probe);
            }
            finally
            {
                // Blocks before fluids: a figure drains the cells it is about to fill, and draining
                // first would let fluid pour back in before the shell lands.
                batch.flush(world, 0);

                // One grouped fluid pass per tick rather than a closure per drained cell.
                drains.flush(world);
            }
        }

        private static void build(World world, Structure structure, StructureDefinition definition,
                                  Drains drains, Blocks.Batch batch, Fluids.Probe probe)
        {
            structure.sizeWalk(definition.figureCount(), definition.decorationCount());

            // One scratch for the slice: the figure-space offset is fractional at odd octants, and
            // allocating inside this loop is not acceptable.
            float[] local = new float[3];

            // One budget for the whole tick, carried across stage boundaries.
            int remaining = structure.perTick;

            while (remaining > 0 && structure.stage < definition.stageCount())
            {
                int active = eligible(structure, definition);
                if (active == 0)
                {
                    // A stage number nothing uses (gaps like 0, 2, 5) is skipped silently.
                    if (advance(structure, definition)) continue;
                    break;
                }

                // The budget is divided among eligible rows, so a stage's row count changes what it
                // looks like, not how long the build takes.
                int share = Math.max(1, remaining / active);

                for (int row = 0; row < rows(definition); row++)
                {
                    if (!eligible(structure, definition, row)) continue;
                    remaining -= row < definition.figureCount()
                        ? step(world, structure, definition, row, share, drains, batch, probe, local)
                        : decorStep(world, structure, definition, row - definition.figureCount(),
                            share, drains, batch, probe, local);
                }

                // The stage is not finished; the leftover budget belongs to it.
                if (!stageDone(structure, definition, structure.stage)) return;
                if (!advance(structure, definition)) break;
            }

            if (!allDone(structure, definition)) return;

            // Sealed once so every later restore is a lockstep walk, not a sort. A non-restoring
            // structure goes straight to DONE and drops out of later ticks.
            structure.ledger.seal();
            structure.phase = definition.restores() ? Structure.HELD : Structure.DONE;
        }

        /**
         * Walks one figure a slice further.
         *
         * @return how many positions it tested, which is what it spent of the tick's budget
         */
        private static int step(World world, Structure structure, StructureDefinition definition,
                                int index, int budget, Drains drains, Blocks.Batch batch,
                                Fluids.Probe probe, float[] local)
        {
            Figure figure = definition.figure(index);
            float radius = structure.radius(index);
            float height = structure.height(index);
            float length = structure.length(index);

            int extent = figure.extent(radius, height, length, Orientation.diagonal(structure.octant));
            int side = extent * 2 + 1;
            int total = walk(side, structure.sweep);

            int from = structure.cursors[index];
            int end = Math.min(total, from + budget);

            for (int i = from; i < end; i++)
            {
                // World offset first (where and in what order), then figure-space offset (which part of
                // the shape). The map is injective at every orientation.
                long at = Orientation.offset(i, side, extent, structure.sweep);
                // A diagonal sweep walks a skewed space, most of which names no block.
                if (at == Orientation.SKIP) continue;

                Orientation.toLocal(at, structure.octant, local);
                if (!figure.contains(local[0], local[1], local[2], radius, height, length)) continue;

                write(world, structure, definition, figure, index, drains, batch, probe,
                    structure.centreX + Orientation.x(at),
                    structure.centreY + Orientation.y(at),
                    structure.centreZ + Orientation.z(at));
            }

            structure.cursors[index] = end;
            int spent = end - from;
            if (end < total) return spent;

            // Per figure, as it finishes: separates "wrote nothing" from "never reached", and shows a
            // formula that failed to parse as a zero extent.
            LOGGER.atInfo().log("structure '%s' figure %d (%s, stage %d) %s %d cells — radius %.1f,"
                + " height %.1f, octant %d, sweep %s, scanned %d",
                definition.name(), index, Figure.nameOf(figure.kind()), figure.stage(),
                figure.writes() ? "wrote" : "drained",
                structure.written[index], radius, height, structure.octant,
                Orientation.nameOfSweep(structure.sweep), total);
            return spent;
        }

        /**
         * Every schedulable row, figures first and decorations after, in one index space because both share
         * one schedule and budget.
         */
        private static int rows(StructureDefinition definition) {
            return definition.figureCount() + definition.decorationCount();
        }

        private static Schedule scheduleOf(StructureDefinition definition, int row)
        {
            return row < definition.figureCount()
                ? definition.figure(row).schedule()
                : definition.decoration(row - definition.figureCount()).schedule();
        }

        /** How many rows may write this tick. */
        private static int eligible(Structure structure, StructureDefinition definition)
        {
            int count = 0;
            for (int row = 0; row < rows(definition); row++)
            {
                if (eligible(structure, definition, row)) count++;
            }
            return count;
        }

        /**
         * Whether one row may write this tick: a row of the current stage, or a row of the next stage
         * once the current one reached its {@code StartAt}. One stage of lookahead only, since
         * {@code StartAt} is defined against the stage directly below.
         */
        private static boolean eligible(Structure structure, StructureDefinition definition, int row)
        {
            if (done(structure, definition, row)) return false;

            Schedule schedule = scheduleOf(definition, row);
            if (schedule.stage() == structure.stage) return true;
            if (schedule.stage() != structure.stage + 1 || !schedule.startsEarly()) return false;

            return progress(structure, definition, structure.stage) >= schedule.startAt();
        }

        /** How far through its scanning a stage is, as a fraction of the positions it has to test. */
        private static float progress(Structure structure, StructureDefinition definition, int stage)
        {
            long scanned = 0;
            long total = 0;

            for (int row = 0; row < rows(definition); row++)
            {
                if (scheduleOf(definition, row).stage() != stage) continue;
                scanned += cursor(structure, definition, row);
                total += positions(structure, definition, row);
            }
            // An empty stage is finished, so a row starting partway through it starts immediately.
            return total == 0 ? 1.0f : (float) ((double) scanned / total);
        }

        private static int cursor(Structure structure, StructureDefinition definition, int row)
        {
            return row < definition.figureCount()
                ? structure.cursor(row)
                : decorCursor(structure, row - definition.figureCount());
        }

        private static int decorCursor(Structure structure, int index)
        {
            int[] cursors = structure.decorCursors;
            return index >= 0 && index < cursors.length ? cursors[index] : 0;
        }

        /**
         * How many positions a row will get through: a figure's bounding-box scan, or a decoration's plan
         * size (1 before it is generated, so it reads as unfinished).
         */
        private static int positions(Structure structure, StructureDefinition definition, int row)
        {
            if (row >= definition.figureCount())
            {
                BlockPlan plan = structure.decorPlan(row - definition.figureCount());
                return plan == null ? 1 : plan.size();
            }

            return walkOf(structure, definition.figure(row), row);
        }

        private static boolean done(Structure structure, StructureDefinition definition, int row) {
            return cursor(structure, definition, row) >= positions(structure, definition, row);
        }

        /**
         * How much of the whole build has been walked, in positions tested: effectively the fraction of
         * {@code BuildSeconds} spent, which {@link #beginClear} scales the collapse by.
         */
        static float built(Structure structure, StructureDefinition definition)
        {
            long scanned = 0;
            long total = 0;

            for (int row = 0; row < rows(definition); row++)
            {
                scanned += cursor(structure, definition, row);
                total += positions(structure, definition, row);
            }
            if (total <= 0) return 1.0f;
            return (float) Math.min(1.0, (double) scanned / total);
        }

        private static boolean stageDone(Structure structure, StructureDefinition definition, int stage)
        {
            for (int row = 0; row < rows(definition); row++)
            {
                if (scheduleOf(definition, row).stage() == stage
                    && !done(structure, definition, row)) return false;
            }
            return true;
        }

        private static boolean allDone(Structure structure, StructureDefinition definition)
        {
            for (int row = 0; row < rows(definition); row++)
            {
                if (!done(structure, definition, row)) return false;
            }
            return true;
        }

        // ======================== DECORATIONS ========================
        /**
         * Generates a decoration the first time its stage opens, then writes it a slice at a time.
         * Deferred to here, not spawn, because placement reads what is already built
         * ({@code Anchor: Floor} probes for the floor disc laid by a lower stage).
         *
         * @return how many positions it spent of the tick's budget
         */
        private static int decorStep(World world, Structure structure, StructureDefinition definition,
                                     int index, int budget, Drains drains, Blocks.Batch batch,
                                     Fluids.Probe probe, float[] local)
        {
            Decoration decoration = definition.decoration(index);
            BlockPlan plan = structure.decorPlan(index);

            if (plan == null)
            {
                plan = Decorations.generate(world, structure, definition, index, local);
                structure.decorPlans[index] = plan;

                LOGGER.atInfo().log("structure '%s' decoration %d (%s, layer %s, stage %d) planned"
                    + " %d positions",
                    definition.name(), index, decoration.describe(),
                    Layers.nameOf(decoration.layer()), decoration.stage(), plan.size());

                // Generation is itself the tick's work for a large theme, so it costs budget.
                return Math.max(1, plan.size() / 4);
            }

            int from = structure.decorCursors[index];
            int end = Math.min(plan.size(), from + budget);

            for (int i = from; i < end; i++)
            {
                // The layer makes this a second ledger row on a position the structure holds; its prior
                // is the figures' block, which is what lifting the theme must reveal.
                long packed = plan.positionAt(i);
                if (declined(structure, decoration.skip(), packed)) continue;
                writePlaced(world, structure, definition, plan, decoration.replace(), decoration.fluids(),
                    decoration.layer(), drains, batch, probe, packed, plan.blockAt(i));
            }

            structure.decorCursors[index] = end;
            return end - from;
        }

        /** Whether a layer-scoped {@code Skip} declines a position; asked before the chunk read. */
        private static boolean declined(Structure structure, int skip, long packed)
        {
            if (skip == Layers.NONE) return false;
            return skip == Layers.ANY
                ? structure.ledger.wrote(packed)
                : structure.ledger.wroteAny(packed, skip);
        }

        /** Opens the next stage. False once there is no next one. */
        private static boolean advance(Structure structure, StructureDefinition definition)
        {
            if (structure.stage + 1 >= definition.stageCount()) return false;
            structure.stage++;
            return true;
        }

        /**
         * One position: record what is there, decide whether it may be overwritten, then write.
         *
         * <p>Block and fluid are decided separately ({@code Replace} and {@code Fluids}); a drain does
         * the second without the first, so the ledger row and the "did anything happen" test consider
         * both.
         */
        private static void write(World world, Structure structure, StructureDefinition definition,
                                  Figure figure, int index, Drains drains, Blocks.Batch batch,
                                  Fluids.Probe probe, int x, int y, int z)
        {
            // Declines are asked before the chunk read.
            long packed = Blocks.pack(x, y, z);
            if (figure.overlap() == Figure.OVERLAP_SKIP && structure.ledger.wrote(packed)) return;
            if (declined(structure, figure.skip(), packed)) return;

            long here = Blocks.stateAt(world, x, y, z);
            if (here == Blocks.NOT_LOADED) return;

            int id = Blocks.stateId(here);
            boolean writes = figure.writes();

            // The block this figure was stamped to write (most use their own; a few pick at spawn).
            int block = structure.block(index, figure);

            if (writes && blocked(figure.replace(), id)) return;

            int fluid = fluidTaken(figure.fluids(), writes, probe, world, x, y, z);
            boolean takes = fluid != Fluids.NONE;

            // Dry ground under a drain figure: record nothing, or every interior position would get a
            // ledger row and the dome would be too large to save.
            if (!writes && !takes) return;

            // A non-restoring structure keeps no ledger at all (why a permanent terraform is cheap). A
            // drain records the id already there as "written", so the restore's verify asks whether
            // anyone touched it. The surface/wall choice is resolved before capture so the ledger
            // records exactly what was written.
            int written = writes ? blockFor(world, figure, block, x, y, z) : id;

            if (definition.restores()
                && !structure.ledger.capture(world, x, y, z, written,
                    definition.protectContainers(), fluid, takes, figure.layer()))
                return;

            if (takes) drains.add(Blocks.pack(x, y, z));

            if (writes)
            {
                // The asset, never null: setBlock requires it, and the write runs in a deferred closure
                // where a null fails invisibly.
                batch.add(packed, written, typeFor(figure, written));
            }
            structure.written[index]++;
        }

        /**
         * The same build, walking an explicit {@link BlockPlan} instead of the figures. No shape test
         * (the plan is the shape), so the budget counts writes.
         */
        private static void buildPlan(World world, Structure structure, StructureDefinition definition,
                                      Drains drains, Blocks.Batch batch, Fluids.Probe probe)
        {
            BlockPlan plan = structure.plan;
            if (plan == null) return;

            int end = Math.min(plan.size(), structure.planCursor + structure.perTick);
            for (int i = structure.planCursor; i < end; i++)
            {
                writePlanned(world, structure, definition, plan, drains, batch, probe, plan.positionAt(i),
                    plan.blockAt(i));
            }
            structure.planCursor = end;

            if (structure.planCursor < plan.size()) return;

            LOGGER.atInfo().log("structure '%s' plan wrote %d of %d positions",
                definition.name(), structure.planWritten, plan.size());

            // Sealed like a figure build, but the lookup index is kept: a planned structure can be
            // re-planned, which asks the ledger what stands at a position.
            structure.ledger.retainIndex(true);
            structure.ledger.seal();
            structure.phase = definition.restores() ? Structure.HELD : Structure.DONE;
        }

        /** One position of the structure's own plan, in the base layer, counted into {@code planWritten}. */
        private static void writePlanned(World world, Structure structure, StructureDefinition definition,
                                         BlockPlan plan, Drains drains, Blocks.Batch batch,
                                         Fluids.Probe probe, long packed, int blockId)
        {
            if (writePlaced(world, structure, definition, plan, plan.replace, plan.fluids, 0, drains, batch,
                probe, packed, blockId)) structure.planWritten++;
        }

        /**
         * One planned position (the structure's plan or a decoration's): capture into {@code layer}, then
         * write. Its own method so the figure path needs no null checks.
         *
         * @return whether the position was captured and written or drained
         */
        private static boolean writePlaced(World world, Structure structure, StructureDefinition definition,
                                           BlockPlan plan, byte replace, byte fluids, int layer, Drains drains,
                                           Blocks.Batch batch, Fluids.Probe probe, long packed, int blockId)
        {
            int x = Blocks.unpackX(packed);
            int y = Blocks.unpackY(packed);
            int z = Blocks.unpackZ(packed);

            long here = Blocks.stateAt(world, x, y, z);
            if (here == Blocks.NOT_LOADED) return false;

            boolean writes = blockId != BlockPlan.NOT_PLACED;
            if (writes && blocked(replace, Blocks.stateId(here))) return false;

            int fluid = fluidTaken(fluids, writes, probe, world, x, y, z);
            boolean takes = fluid != Fluids.NONE;

            if (!writes && !takes) return false;

            if (definition.restores()
                && !structure.ledger.capture(world, x, y, z, writes ? blockId : Blocks.stateId(here),
                    definition.protectContainers(), fluid, takes, layer))
                return false;

            if (takes) drains.add(packed);

            if (writes) batch.add(packed, blockId, plan.typeOf(blockId));
            return true;
        }

        /** The fluid a write here takes: Auto drains only what it builds into, Clear the whole volume. */
        private static int fluidTaken(byte fluids, boolean writes, Fluids.Probe probe, World world,
                                      int x, int y, int z)
        {
            boolean draining = fluids == Figure.FLUIDS_CLEAR || (writes && fluids == Figure.FLUIDS_AUTO);
            return draining ? probe.stateAt(world, x, y, z) : Fluids.NONE;
        }

        /**
         * Pays down what a re-plan left owing: positions to rewrite, then positions to hand back.
         * Rewrites first, so a merge seam is briefly thick rather than briefly open. Paced against the
         * build budget.
         */
        private static void settle(World world, Structure structure, StructureDefinition definition)
        {
            BlockPlan plan = structure.plan;
            if (plan == null || (plan.conformPending() == 0 && plan.orphanPending() == 0)) return;

            int budget = Math.max(1, structure.perTick);
            Drains drains = new Drains();
            Blocks.Batch batch = new Blocks.Batch();
            Fluids.Probe probe = new Fluids.Probe();

            try
            {
                while (budget > 0 && plan.conformPending() > 0)
                {
                    long packed = plan.nextConform();
                    if (packed == -1L) break;

                    int entry = plan.entryAt(packed);
                    if (entry < 0) continue;

                    int row = structure.ledger.rowAt(packed);
                    if (row < 0)
                    {
                        // New to the shape: full write, so the ledger learns what was underneath.
                        writePlanned(world, structure, definition, plan, drains, batch, probe,
                            packed, plan.blockAt(entry));
                    }
                    else
                    {
                        // Already ours: repaint without re-capturing, or the collapse would hand back
                        // our own previous block instead of the terrain.
                        plan.paint(world, structure.ledger, entry, plan.blockAt(entry), 0, batch);
                    }
                    budget--;
                }

                // Flushed between the loops: both defer to the world thread in queue order, so the
                // rewrites must be queued before the releases.
                batch.flush(world, 0);

                while (budget > 0 && plan.orphanPending() > 0)
                {
                    long packed = plan.nextOrphan();
                    if (packed == -1L) break;
                    structure.ledger.restoreOne(world, 0, packed);
                    budget--;
                }
            }
            finally
            {
                // A no-op unless the conform loop threw part-way.
                batch.flush(world, 0);
                drains.flush(world);
            }

            plan.compactQueues();
        }

        /** Whether {@code Replace} refuses this position. */
        private static boolean blocked(byte replace, int id)
        {
            if (replace == Figure.REPLACE_ALL) return false;
            // Solid refuses emptiness; clutter counts as empty so a re-themed meadow has no stone flowers.
            if (replace == Figure.REPLACE_SOLID) return id == Blocks.air() || Blocks.clutter(id);
            // Occupied: everything standing, clutter included (what a carve takes, what a claim wants).
            if (replace == Figure.REPLACE_OCCUPIED) return id == Blocks.air();
            if (id == Blocks.air()) return false;
            return replace == Figure.REPLACE_EMPTY || !Blocks.clutter(id);
        }

        /**
         * Which block a figure writes at one position. A figure with a {@code Surface} writes it where
         * nothing stands on top (air or clutter above), else its wall block, so a re-theme follows the
         * terrain. An unloaded neighbour reads as covered, avoiding floor stripes along chunk seams.
         */
        private static int blockFor(World world, Figure figure, int block, int x, int y, int z)
        {
            if (!figure.resurfaces()) return block;

            long above = Blocks.stateAt(world, x, y + 1, z);
            if (above == Blocks.NOT_LOADED) return block;

            int id = Blocks.stateId(above);
            return id == Blocks.air() || Blocks.clutter(id) ? figure.surfaceBlockId() : block;
        }

        /**
         * The block asset to write beside an id, or null to let the batch resolve it at the flush (a
         * block picked at spawn has no asset held).
         */
        @Nullable
        private static BlockType typeFor(Figure figure, int written)
        {
            if (written == figure.blockId()) return figure.blockType();
            if (written == figure.surfaceBlockId()) return figure.surfaceBlockType();
            return null;
        }

        /** Gives the world back, a slice at a time (paced like the build). */
        private static void clear(World world, Structure structure, StructureDefinition definition)
        {
            if (!definition.restores() || structure.ledger.restoreSome(world, 0, structure.clearPerTick))
                structure.phase = Structure.DONE;
        }

        /**
         * Flags the carrier as ended, for the load path: a structure collapsing after a restart would
         * otherwise leave a live invisible entity (and its area hooks) behind. Flagged rather than
         * {@code end()}, because {@code OnEnd} handlers are about the dome running out, not a restart.
         */
        private static void retire(ArchetypeChunk<EntityStore> chunk, int entityIdx)
        {
            ConstructEntity construct = chunk.getComponent(entityIdx, CONSTRUCT_TYPE);
            if (construct != null) construct.ended = true;
        }
    }

    /**
     * The positions one tick of a build drained, flushed together so the fluid layer is written once per
     * chunk ({@link Fluids#clearAll} groups the sorted positions). Lazily allocated.
     */
    private static final class Drains
    {
        private static final long[] NONE = new long[0];

        private long[] positions = NONE;
        private int count;

        void add(long packed)
        {
            if (this.count == this.positions.length)
                this.positions = java.util.Arrays.copyOf(this.positions, Math.max(256, this.count * 2));

            this.positions[this.count++] = packed;
        }

        void flush(World world)
        {
            if (this.count == 0) return;

            java.util.Arrays.sort(this.positions, 0, this.count);
            // No reflow: a drained volume must stay drained while the structure stands.
            Fluids.clearAll(world, this.positions, this.count, false);
            this.count = 0;
        }
    }

    // ======================== PHASE CHANGES ========================
    /**
     * Whether a structure found standing after a restart keeps standing: {@code OnEnd} never,
     * {@code Never} always, {@code Saved} only if its ledger fit on disk (otherwise it could never be
     * restored).
     */
    private static boolean kept(Structure structure, StructureDefinition definition)
    {
        if (!definition.survivesRestart()) return false;
        if (!definition.restores() || definition.persistsOnCarrier()) return true;

        if (structure.ledger.isEmpty())
        {
            LOGGER.atWarning().log("structure '%s' asked to be Saved but its ledger did not fit in %d"
                + " rows, so it is being collapsed instead. Make it smaller, or author Restore: Never"
                + " if it is meant to be permanent",
                definition.name(), StructureDefinition.MAX_SAVED_ROWS);
            return false;
        }
        return true;
    }

    /**
     * Turns a structure to collapsing and works out how fast. Called from the construct's end, which
     * then keeps the entity alive until the collapse finishes.
     */
    public static void beginClear(Structure structure, StructureDefinition definition, int tps)
    {
        // Razing already counts as coming down; flipping it to CLEARING would find an empty ledger and
        // abandon the rest of the raze.
        if (structure.phase == Structure.CLEARING || structure.phase == Structure.RAZING
            || structure.phase == Structure.DONE) return;

        // Sealing here lets an interrupted formation unwind exactly what it managed to write.
        structure.ledger.seal();

        // Asked while the phase still says BUILDING.
        float seconds = clearSecondsFor(structure, definition);

        structure.phase = Structure.CLEARING;
        structure.clearPerTick = rowsPerTick(structure.ledger.rows(), seconds, tps);
        orderCollapse(structure, definition);
    }

    /**
     * How long this collapse should take: {@code ClearSeconds} for a finished structure, scaled by
     * {@link Tick#built} for one caught part way up, so the block rate matches the expansion (otherwise
     * a barely formed dome dribbles a few blocks over the full time). A plan-built structure keeps the
     * authored time: its figures never walk, so the fraction would read zero.
     */
    private static float clearSecondsFor(Structure structure, StructureDefinition definition)
    {
        if (structure.phase != Structure.BUILDING || structure.plan != null) return structure.clearSeconds;
        return structure.clearSeconds * Tick.built(structure, definition);
    }

    /**
     * Makes the ledger hand rows back as a wavefront rather than in storage order (sorted by chunk, which
     * would empty one column at a time). The rank is the build's own walk
     * ({@link Orientation#along}), so a dome comes down the way it went up; {@code ClearSweep} defaults
     * to the build's. The centre is copied into locals because the rank runs once per row.
     */
    private static void orderCollapse(Structure structure, StructureDefinition definition)
    {
        byte sweep = definition.clearSweep(structure.sweep);
        int centreX = structure.centreX;
        int centreY = structure.centreY;
        int centreZ = structure.centreZ;

        structure.ledger.restoreOrder(
            (x, y, z) -> Orientation.along(x - centreX, y - centreY, z - centreZ, sweep));
    }

    /**
     * Turns a structure to razing and rewinds its walk. Paced with {@link #pace} (positions tested),
     * not {@code rowsPerTick} (rows given back), which differ by an order of magnitude for a shell.
     */
    public static void beginRaze(Structure structure, StructureDefinition definition, int tps)
    {
        structure.sizeWalk(definition.figureCount(), definition.decorationCount());
        structure.rewind();
        // Stages come down in reverse: whatever was laid on top is lifted first.
        structure.stage = Math.max(0, definition.stageCount() - 1);
        structure.phase = Structure.RAZING;
        structure.perTick = pace(definition, structure, structure.clearSeconds, tps);
    }

    /**
     * Takes the structure down by re-walking its figures, for when there is no ledger. A position is
     * cleared only if it still holds the id its figure wrote, so later player edits survive and an
     * interrupted raze can restart safely. Air-writing figures are skipped.
     */
    private static void raze(World world, Structure structure, StructureDefinition definition)
    {
        structure.sizeWalk(definition.figureCount(), definition.decorationCount());

        int remaining = structure.perTick;
        float[] local = new float[3];

        while (remaining > 0 && structure.stage >= 0)
        {
            int active = razingCount(structure, definition);
            if (active == 0)
            {
                structure.stage--;
                continue;
            }

            int share = Math.max(1, remaining / active);

            for (int index = 0; index < definition.figureCount(); index++)
            {
                if (!razing(structure, definition, index)) continue;
                remaining -= razeStep(world, structure, definition, index, share, local);
            }

            if (razingCount(structure, definition) > 0) return;
            structure.stage--;
        }

        if (structure.stage < 0) structure.phase = Structure.DONE;
    }

    /** How many figures of the stage being razed still have scanning left. */
    private static int razingCount(Structure structure, StructureDefinition definition)
    {
        int active = 0;
        for (int index = 0; index < definition.figureCount(); index++)
        {
            if (razing(structure, definition, index)) active++;
        }
        return active;
    }

    /** Whether a row belongs to the stage being razed and still has scanning left. */
    private static boolean razing(Structure structure, StructureDefinition definition, int index)
    {
        Figure figure = definition.figure(index);
        if (figure.stage() != structure.stage) return false;
        return structure.cursor(index) < walkOf(structure, figure, index);
    }

    /**
     * Re-walks one figure a slice further, clearing what it still owns.
     *
     * @return how many positions it tested
     */
    private static int razeStep(World world, Structure structure, StructureDefinition definition,
                                int index, int budget, float[] local)
    {
        Figure figure = definition.figure(index);
        float radius = structure.radius(index);
        float height = structure.height(index);
        float length = structure.length(index);

        int extent = figure.extent(radius, height, length, Orientation.diagonal(structure.octant));
        int side = extent * 2 + 1;
        int total = walk(side, structure.sweep);

        int from = structure.cursors[index];
        int end = Math.min(total, from + budget);

        // What this figure actually wrote (it may have picked its block at spawn).
        int block = structure.block(index, figure);

        // A figure that wrote no block (a pure drain) leaves nothing to match.
        if (figure.writes() && block != Blocks.air())
        {
            for (int i = from; i < end; i++)
            {
                // The same decode the build used.
                long at = Orientation.offset(i, side, extent, structure.sweep);
                if (at == Orientation.SKIP) continue;

                Orientation.toLocal(at, structure.octant, local);
                if (!figure.contains(local[0], local[1], local[2], radius, height, length)) continue;

                int x = structure.centreX + Orientation.x(at);
                int y = structure.centreY + Orientation.y(at);
                int z = structure.centreZ + Orientation.z(at);

                if (Blocks.idAt(world, x, y, z) != block) continue;

                Blocks.clear(world, x, y, z, 0);
                structure.written[index]++;
            }
        }

        structure.cursors[index] = end;
        if (end < total) return end - from;

        LOGGER.atInfo().log("structure '%s' figure %d (%s, stage %d) razed %d blocks — no ledger to restore from",
            definition.name(), index, Figure.nameOf(figure.kind()), figure.stage(),
            structure.written[index]);
        return end - from;
    }

    /** Whether this structure still has work to do, and therefore whether its entity must stay. */
    public static boolean isClearing(@Nullable Structure structure) {
        return structure != null
            && (structure.phase == Structure.CLEARING || structure.phase == Structure.RAZING);
    }

    private static int rowsPerTick(int rows, float seconds, int tps)
    {
        if (seconds <= 0.0f || rows <= 0) return Integer.MAX_VALUE;
        return (int) Math.max(1L, rows / ticks(seconds, tps));
    }

    // ======================== PLANNED STRUCTURES ========================
    /**
     * Hands a structure an explicit shape to build instead of its figures, before its first writing
     * tick; pacing, ledger and collapse are unchanged. Arms the ledger's position lookup
     * ({@link BlockLedger#retainIndex}) since a planned structure can be re-planned.
     */
    public static void installPlan(Structure structure, BlockPlan plan, float seconds, int tps)
    {
        structure.plan = plan;
        structure.planCursor = 0;
        structure.planWritten = 0;
        structure.ledger.retainIndex(true);
        structure.perTick = planPerTick(plan.size(), seconds, tps);

        // A plan handed over mid-collapse is never walked; the phase is left alone.
        if (structure.phase == Structure.HELD || structure.phase == Structure.BUILDING)
            structure.phase = Structure.BUILDING;
    }

    /**
     * Re-shapes a standing structure to a new plan in place, by diffing: shared positions stay, changed
     * ones are queued for rewrite, dropped ones for hand-back, all drained under the per-tick budget (no
     * blink from tearing down and rebuilding). Only on a finished (HELD) structure.
     *
     * @return whether the re-plan was taken
     */
    public static boolean replan(Structure structure, BlockPlan next, float seconds, int tps)
    {
        if (structure.phase != Structure.HELD) return false;

        BlockPlan current = structure.plan;
        if (current == null)
        {
            // Built from figures: the ledger is the only record of its shape; plan-driven from here on.
            current = new BlockPlan();
            current.adoptLedgerShape(structure.ledger);
            structure.plan = current;
            structure.planCursor = current.size();
            structure.ledger.retainIndex(true);
        }

        current.transfer(next, structure.ledger);

        // Paced by the work owed, not the whole plan.
        int owed = current.conformPending() + current.orphanPending();
        structure.perTick = planPerTick(owed, seconds, tps);
        return true;
    }

    /** Positions per tick to walk {@code total} of them across {@code seconds}. */
    private static int planPerTick(int total, float seconds, int tps)
    {
        if (seconds <= 0.0f || total <= 0) return MAX_PER_TICK;
        return (int) Math.min(MAX_PER_TICK, Math.max(1L, (long) total / ticks(seconds, tps)));
    }

    /**
     * Gives the world back when the structure's entity goes away, off the engine's removal hook so no
     * removal path can skip it.
     */
    public static final class Restore extends RefSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(STRUCTURE_TYPE);
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason,
                                  @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason,
                                   @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Structure structure = store.getComponent(ref, STRUCTURE_TYPE);
            if (structure == null || structure.phase == Structure.DONE) return;

            StructureDefinition definition = structure.definition();
            if (definition == null || !definition.restores()) return;

            // Unload is not removal: the structure returns with its chunk.
            if (reason == RemoveReason.UNLOAD) return;

            // Anything else is final and there are no more ticks, so the teardown happens in one pass.
            World world = store.getExternalData().getWorld();

            // No ledger (a raze under way, or rows too many to save): raze unpaced. Not while BUILDING,
            // where an empty ledger means nothing was written yet, and razing would clear matching
            // blocks that were never ours.
            if (structure.ledger.isEmpty() && structure.phase != Structure.BUILDING)
            {
                structure.rewind();
                structure.perTick = Integer.MAX_VALUE;
                raze(world, structure, definition);
                structure.phase = Structure.DONE;
                structure.ledger.unclaim();
                return;
            }

            structure.ledger.seal();
            structure.ledger.restore(world, 0);
            structure.phase = Structure.DONE;
            // An unload never reaches here: its weak registry reference empties on its own and the
            // structure re-claims on its first tick back.
            structure.ledger.unclaim();
        }
    }

    /**
     * Index steps in one figure's walk (a diagonal sweep walks about four times the cube), clamped so an
     * absurd radius cannot wrap the cursor negative.
     */
    private static int walk(int side, byte sweep) {
        return (int) Math.min(Integer.MAX_VALUE, Orientation.span(side, sweep));
    }

    /** The {@link #walk} of one figure at its stamped size. */
    private static int walkOf(Structure structure, Figure figure, int index)
    {
        int extent = figure.extent(structure.radius(index), structure.height(index),
            structure.length(index), Orientation.diagonal(structure.octant));
        return walk(extent * 2 + 1, structure.sweep);
    }

    /** Ticks in {@code seconds}, at least 1. */
    private static long ticks(float seconds, int tps) {
        return Math.max(1L, (long) Math.ceil(seconds * Math.max(1, tps)));
    }

    /**
     * Positions a tick may test given the walk's allowed duration, counting the same index space the
     * walk steps through (skips included), so a diagonal build is not four times slower.
     */
    public static int pace(StructureDefinition definition, Structure structure, float seconds, int tps)
    {
        long total = 0;
        boolean diagonal = Orientation.diagonal(structure.octant);

        for (int i = 0; i < definition.figureCount(); i++)
        {
            int extent = definition.figure(i)
                .extent(structure.radius(i), structure.height(i), structure.length(i), diagonal);
            total += Orientation.span(extent * 2 + 1, structure.sweep);
        }

        if (seconds <= 0.0f) return MAX_PER_TICK;

        return (int) Math.min(MAX_PER_TICK, Math.max(1L, total / ticks(seconds, tps)));
    }
}
