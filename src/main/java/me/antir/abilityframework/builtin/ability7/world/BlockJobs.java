package me.antir.abilityframework.builtin.ability7.world;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.world.BlockLedger;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.world.Fluids;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Block writes that outlive the op that made them: structures built a slice per tick, and anything
 * that must be put back (a dome when its domain ends, a wall after N seconds). Each job keeps a
 * {@link BlockLedger} of what it covered; restoring gives back only positions that still hold what the
 * job wrote, so a player's edits since are left alone.
 *
 * <p>Per world, touched only on the world thread. Not persisted: a job that is mid-life when the world
 * stops leaves its blocks standing.
 */
public final class BlockJobs
{
    /** A plan entry that only clears (interior air): not written when the cell is already empty. */
    public static final int CLEAR = Integer.MIN_VALUE;

    public static final class Job
    {
        /** The owned entity whose end restores this job; null for a timed one. */
        @Nullable
        final Ref<EntityStore> holder;
        final BlockLedger ledger = new BlockLedger();
        long[] plan;
        int[] ids;
        int planCount;
        int cursor;
        int perTick;
        int restorePerTick;
        int settings;
        long restoreTick = Long.MAX_VALUE;
        boolean restoring;
        boolean claim;

        Job(@Nullable Ref<EntityStore> holder) {
            this.holder = holder;
        }

        public boolean building() {
            return !restoring && cursor < planCount;
        }

        /** Where a placement made outside the job records its priors. */
        public BlockLedger ledger() {
            return ledger;
        }

        /** Positions given back per tick, once the size of what it holds is known. */
        public void restorePace(int perTick) {
            restorePerTick = Math.max(1, perTick);
        }
    }

    private final List<Job> jobs = new ArrayList<>();

    public boolean isEmpty() {
        return jobs.isEmpty();
    }

    /**
     * A structure to build a slice per tick. {@code ids} entries are block ids or {@link #CLEAR}.
     *
     * @param rank            the order it is given back in (smaller first)
     * @param perTick         positions placed per tick
     * @param restorePerTick  positions given back per tick once it ends
     * @param claim           whether ability carves must step around it while it stands
     */
    public Job build(World world, @Nullable Ref<EntityStore> holder, long[] plan, int[] ids, int count,
                     BlockLedger.Rank rank, int perTick, int restorePerTick, long restoreTick, int settings, boolean claim)
    {
        Job job = new Job(holder);
        job.plan = plan;
        job.ids = ids;
        job.planCount = count;
        job.perTick = Math.max(1, perTick);
        job.restorePerTick = Math.max(1, restorePerTick);
        job.restoreTick = restoreTick;
        job.settings = settings;
        job.claim = claim;
        // A wavefront, not chunk order (which would empty the dome a column at a time).
        job.ledger.restoreOrder(rank);
        if (claim) job.ledger.claimInto(world);
        jobs.add(job);
        return job;
    }

    /** An already-written placement (its ledger filled by the caller) that will be put back. */
    public Job hold(World world, @Nullable Ref<EntityStore> holder, long restoreTick, int restorePerTick, int settings)
    {
        Job job = new Job(holder);
        job.plan = new long[0];
        job.ids = new int[0];
        job.restoreTick = restoreTick;
        job.restorePerTick = Math.max(1, restorePerTick);
        job.settings = settings;
        jobs.add(job);
        return job;
    }

    /** The holder ended: everything it held starts coming back. */
    public void released(Ref<EntityStore> holder)
    {
        for (Job job : jobs)
        {
            if (job.holder != null && OwnedRoster.same(job.holder, holder)) job.restoring = true;
        }
    }

    public void tick(@Nullable World world, long now)
    {
        if (jobs.isEmpty() || world == null) return;
        for (int i = 0; i < jobs.size(); i++)
        {
            Job job = jobs.get(i);
            if (!job.restoring && (now >= job.restoreTick || job.holder != null && !job.holder.isValid())) job.restoring = true;
            if (!job.restoring)
            {
                if (job.cursor < job.planCount) step(world, job);
                continue;
            }
            if (job.ledger.restoreSome(world, job.settings | SetBlockSettings.NO_SEND_PARTICLES, job.restorePerTick))
            {
                job.ledger.claimInto(null);
                jobs.remove(i--);
            }
        }
    }

    /** One slice of a build: record each prior, then write the slice in one chunk-grouped pass. */
    private static void step(World world, Job job)
    {
        int end = Math.min(job.planCount, job.cursor + job.perTick);
        int n = end - job.cursor;
        long[] positions = new long[n];
        int[] ids = new int[n];
        BlockType[] types = new BlockType[n];
        long[] drained = null;
        int written = 0, drains = 0;
        Fluids.Probe probe = new Fluids.Probe();
        int air = Blocks.air();
        for (int i = job.cursor; i < end; i++)
        {
            long p = job.plan[i];
            int x = Blocks.unpackX(p), y = Blocks.unpackY(p), z = Blocks.unpackZ(p);
            int want = job.ids[i] == CLEAR ? air : job.ids[i];
            int here = Blocks.idAt(world, x, y, z);
            if (here == Integer.MIN_VALUE || Blocks.indestructible(here)) continue;
            int fluid = probe.stateAt(world, x, y, z);
            boolean takesFluid = fluid != Fluids.NONE;
            if (here == want && !takesFluid) continue;
            // Somebody else's claim (another dome) is not ours to overwrite.
            if (here != air && !Blocks.clutter(here) && !Blocks.breakable(world, x, y, z) && !job.ledger.holds(p)) continue;
            if (!job.ledger.capture(world, x, y, z, want, true, fluid, takesFluid, 0)) continue;
            if (here != want)
            {
                positions[written] = p;
                ids[written] = want;
                types[written] = BlockType.getAssetMap().getAsset(want);
                written++;
            }
            if (takesFluid)
            {
                if (drained == null) drained = new long[n];
                drained[drains++] = p;
            }
        }
        job.cursor = end;
        if (written > 0) Blocks.writeAll(world, positions, ids, types, written, job.settings);
        if (drains > 0)
        {
            Arrays.sort(drained, 0, drains);
            Fluids.clearAll(world, drained, drains, false);
        }
    }

    /** Gives every job back at once (the world is shutting down or the module reloads). */
    public void restoreAll(@Nullable World world)
    {
        if (world == null) return;
        for (Job job : jobs)
        {
            job.ledger.restore(world, job.settings | SetBlockSettings.NO_SEND_PARTICLES);
            job.ledger.claimInto(null);
        }
        jobs.clear();
    }
}
