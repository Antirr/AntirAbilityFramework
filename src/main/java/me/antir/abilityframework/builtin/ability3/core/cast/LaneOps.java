package me.antir.abilityframework.builtin.ability3.core.cast;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerService;

/**
 * THE lane algebra, now that lane-taking work lives in two components. A lane means EXCLUSION
 * and nothing else, so the only question is "is my lane occupied, and does my policy evict the
 * occupant" — but the occupant may be a {@link Cast} or a {@link Runner}, and neither may
 * pretend the other is not there.
 *
 * <p>Everything here is press-frequency, never tick-frequency: a linear scan over 1–4 live
 * entries per container, evaluated once per suspending start.
 */
public final class LaneOps
{
    private LaneOps() {}

    /**
     * The READ-ONLY verdict, also usable as a precheck dry-run. Scans BOTH containers; nothing
     * is stopped or added. @return {@link RunnerOps#START_OK} or {@link RunnerOps#START_REJECTED}.
     */
    public static byte check(CastState casts, Runners runners, int lane, int band, byte ownLanePolicy)
    {
        if (lane == Lanes.NONE) return RunnerOps.START_OK;
        if (casts != null)
        {
            for (int i = 0; i < casts.count(); i++)
            {
                Cast active = casts.at(i);
                if (active.isEnding() || active.lane != lane) continue;
                if (ownLanePolicy == RunnerOps.POLICY_REPLACE && band >= active.band) continue;
                return RunnerOps.START_REJECTED;
            }
        }
        if (runners != null)
        {
            for (int i = 0; i < runners.count(); i++)
            {
                Runner active = runners.at(i);
                if (active.isEnding() || active.lane != lane) continue;
                if (ownLanePolicy == RunnerOps.POLICY_REPLACE && band >= active.band) continue;
                return RunnerOps.START_REJECTED;
            }
        }
        return RunnerOps.START_OK;
    }

    /** {@link #check} against whatever the entity currently holds (either component may be absent). */
    public static byte check(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                             Ref<EntityStore> owner, int lane, int band, byte ownLanePolicy)
    {
        if (lane == Lanes.NONE) return RunnerOps.START_OK;
        RunnerService service = store.getResource(RunnerService.getResourceType());
        long tick = store.getExternalData().getWorld().getTick();
        return check(service.castsFor(commandBuffer, owner, tick, false),
            service.runnersFor(commandBuffer, owner, tick, false), lane, band, ownLanePolicy);
    }

    /**
     * Evicts the incumbents an own-lane Replace displaces, in BOTH containers. Called only after
     * {@link #check} returned OK, so reaching an occupant here means the policy passed it.
     */
    public static void evict(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                             Ref<EntityStore> owner, int lane)
    {
        if (lane == Lanes.NONE) return;
        RunnerService service = store.getResource(RunnerService.getResourceType());
        long tick = store.getExternalData().getWorld().getTick();
        CastState casts = service.castsFor(commandBuffer, owner, tick, false);
        // Downward in both: ending swap-removes.
        if (casts != null)
        {
            for (int i = casts.count() - 1; i >= 0; i--)
            {
                if (i >= casts.count()) continue;
                Cast active = casts.at(i);
                if (active.isEnding() || active.lane != lane) continue;
                CastOps.end(store, commandBuffer, owner, casts, active, RunnerOps.END_INTERRUPT);
            }
        }
        Runners runners = service.runnersFor(commandBuffer, owner, tick, false);
        if (runners != null)
        {
            for (int i = runners.count() - 1; i >= 0; i--)
            {
                if (i >= runners.count()) continue;
                Runner active = runners.at(i);
                if (active.isEnding() || active.lane != lane) continue;
                RunnerOps.end(store, commandBuffer, owner, runners, active, RunnerOps.END_INTERRUPT);
            }
        }
    }
}
