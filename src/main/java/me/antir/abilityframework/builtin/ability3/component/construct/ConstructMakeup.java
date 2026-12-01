package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.*;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.*;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;

/**
 * The clone-configure-attach steps shared by every construct makeup site — the inline
 * path (SpawnConstruct's own Area/Reservoir/BlockStructure fields) and the asset path
 * (ConstructAssetSystem filling what the spawner didn't supply) attach the SAME way, so
 * how a component is armed lives here and only the prototype source/guards differ.
 */
public final class ConstructMakeup
{
    private ConstructMakeup()
    {
    }

    /** Clones the prototype, points it at the program its actions run against, and attaches. */
    public static void attachReservoir(Holder<EntityStore> holder, Reservoir prototype, AbilityProgram program)
    {
        Reservoir reservoir = (Reservoir) prototype.clone();
        reservoir.setProgram(program);
        holder.putComponent(Reservoir.getComponentType(), reservoir);
    }

    /** Clones the prototype, arms it, and attaches; the first snapshot lands next tick. */
    public static void attachArea(Holder<EntityStore> holder, Area prototype, AbilityProgram program, int level, long tick)
    {
        Area area = (Area) prototype.clone();
        area.arm(program, level);
        area.setNextSnapshotTick(tick + 1);
        holder.putComponent(Area.getComponentType(), area);
    }

    /**
     * Clones the prototype, places it into the world at the spawn position, and attaches.
     * {@code owner} is the construct's caster — the entity block protection judges the
     * placement against; null for an ownerless construct.
     */
    public static void attachBlockStructure(Holder<EntityStore> holder, BlockStructure prototype, World world,
                                            @javax.annotation.Nullable Ref<EntityStore> owner, double x, double y, double z)
    {
        BlockStructure structure = (BlockStructure) prototype.clone();
        structure.place(world, owner, x, y, z);
        holder.putComponent(BlockStructure.getComponentType(), structure);
    }

    /**
     * A deterministic per-entity offset in {@code [0, intervalTicks)} added ONCE to a repeating
     * pulse schedule. Constructs spawned by the same cast (volleys, multi-area domains) otherwise
     * start identical intervals on the same tick and every subsequent pulse of every sibling lands
     * together — comb-shaped load with idle ticks between spikes. A one-time phase offset spreads
     * the same total work flat across the interval; the period itself never changes.
     */
    public static int pulsePhase(int seed, int intervalTicks)
    {
        if (intervalTicks <= 1) return 0;
        return Math.floorMod(seed * 0x9E3779B9, intervalTicks);
    }

    /**
     * Installs the construct-lifetime expiry on the Sequencer: at {@code lifeTicks} it runs
     * OnExpire and removes the construct. OnExpire therefore fires only on timeout — anything
     * that despawns the construct earlier removes it before this op runs — and the TIMELINE
     * suspension channel freezes the countdown. Every lifetime site (projectile spawn, asset
     * makeup) schedules through here so the lifetime model lives in one place.
     */
    public static void scheduleLifetimeExpiry(Sequencer sequencer, AbilityProgram program, ActionList onExpire, int lifeTicks)
    {
        if (sequencer == null || lifeTicks <= 0) return;
        sequencer.schedule(Suspension.TIMELINE, lifeTicks, (store, commandBuffer, construct) ->
        {
            ConstructActions.run(store, commandBuffer, construct, program, onExpire, null);
            commandBuffer.removeEntity(construct, RemoveReason.REMOVE);
        });
    }
}
