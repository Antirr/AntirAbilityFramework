package me.antir.abilityframework.builtin.ability.data.cooldown;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.data.actions.resource.ICost;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A read-only snapshot of an ability's cooldowns as a player sees them: a sweep fraction and a
 * countdown. The single place that decides which of an ability's rows (own, per-move, tag) a tile
 * shows, so every readout agrees.
 */
public final class CooldownView
{
    public static final CooldownView READY = new CooldownView(0L, 0L);

    private final long remainingTicks;
    /** The full period this wait started from, for the sweep. */
    private final long periodTicks;

    private CooldownView(long remainingTicks, long periodTicks)
    {
        this.remainingTicks = remainingTicks;
        this.periodTicks = periodTicks;
    }

    public boolean isBlocking() {
        return this.remainingTicks > 0L;
    }

    public long remainingTicks() {
        return this.remainingTicks;
    }

    public float remainingSeconds(int tps) {
        return tps <= 0 ? 0.0f : (float) this.remainingTicks / tps;
    }

    /** How much of the wait is left, 0..1; 0 when nothing is recovering. */
    public float remainingFraction()
    {
        if (this.remainingTicks <= 0L || this.periodTicks <= 0L) return 0.0f;
        float fraction = (float) this.remainingTicks / this.periodTicks;
        return fraction > 1.0f ? 1.0f : fraction;
    }

    /**
     * The longest wait across an ability's own row, every move's rows, and any tag row gating it.
     * Moves come from the caster's modded copy.
     */
    @Nonnull
    public static CooldownView of(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> ref,
                                  @Nullable String abilityId, long tick, int tps)
    {
        if (abilityId == null || abilityId.isEmpty() || !ref.isValid()) return READY;

        AbilityCooldownsComponent cooldowns = access.getComponent(ref, AbilityCooldownsComponent.getComponentType());
        if (cooldowns == null) return READY;

        CooldownView worst = ofKey(cooldowns, CooldownKeys.ability(abilityId), tick, tps);

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, ref, abilityId, tick, tps);
        if (compiled != null)
        {
            for (String moveName : compiled.moveNames())
            {
                if (moveName.isEmpty()) continue;
                worst = longer(worst, ofKey(cooldowns, CooldownKeys.move(abilityId, moveName), tick, tps));
            }

            // Rows the moves require under other spellings (a shared Group, a tag filter).
            for (Program move : compiled.moves()) worst = required(worst, cooldowns, move, tick, tps);
            worst = tagGated(worst, cooldowns, compiled, tick, tps);
        }
        return worst;
    }

    /**
     * The wait on one move: every cooldown row its requirements name (the same ones {@code CostGate}
     * checks) plus any gating tag row. The ability's own row is not read unconditionally; a
     * file-level block reaches every move through the requirements the compiler merges in.
     */
    @Nonnull
    public static CooldownView ofMove(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> ref,
                                      @Nullable String abilityId, @Nullable String moveName, long tick, int tps)
    {
        if (abilityId == null || abilityId.isEmpty() || !ref.isValid()) return READY;

        AbilityCooldownsComponent cooldowns = access.getComponent(ref, AbilityCooldownsComponent.getComponentType());
        if (cooldowns == null) return READY;

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, ref, abilityId, tick, tps);
        if (compiled == null) return READY;

        CooldownView worst = required(READY, cooldowns, moveOf(compiled, moveName), tick, tps);
        return tagGated(worst, cooldowns, compiled, tick, tps);
    }

    /** The longer of {@code worst} and every cooldown row a program's requirements name. */
    @Nonnull
    private static CooldownView required(CooldownView worst, AbilityCooldownsComponent cooldowns,
                                         @Nullable Program program, long tick, int tps)
    {
        if (program == null) return worst;
        for (ICost cost : program.requirements())
        {
            int key = cost.cooldownKey();
            if (key != CooldownKeys.UNKNOWN) worst = longer(worst, ofKey(cooldowns, key, tick, tps));
        }
        return worst;
    }

    /** The longer of {@code worst} and any tag row gating the ability's tags, shared by every move. */
    @Nonnull
    private static CooldownView tagGated(CooldownView worst, AbilityCooldownsComponent cooldowns,
                                         ProgramRegistry.Compiled compiled, long tick, int tps)
    {
        Program program = compiled.execute();
        if (program == null) return worst;

        int gating = cooldowns.pool().gatingRow(program.tags(), tick, tps);
        return gating >= 0 ? longer(worst, ofRow(cooldowns.pool(), gating, tick, tps)) : worst;
    }


    /** The compiled program for a named move, or the top-level {@code Execute} when none is named. */
    @Nullable
    private static Program moveOf(@Nonnull ProgramRegistry.Compiled compiled, @Nullable String moveName)
    {
        if (moveName == null || moveName.isEmpty()) return compiled.execute();

        String[] names = compiled.moveNames();
        for (int i = 0; i < names.length; i++)
        {
            if (moveName.equals(names[i])) return compiled.move(i);
        }
        return null;
    }

    /** One key's view; a key with no row reads as ready. */
    @Nonnull
    private static CooldownView ofKey(AbilityCooldownsComponent cooldowns, int keyId, long tick, int tps)
    {
        CooldownPool pool = cooldowns.pool();
        int row = pool.rowOf(keyId);
        return row < 0 ? READY : ofRow(pool, row, tick, tps);
    }

    /**
     * One row's view. Only {@code Duration} (locked out) and {@code Between} (charges in hand) are
     * shown; a {@code Recover} trickle blocks nothing and reads as {@link #READY}. The period is
     * whichever clock the remaining time came off.
     */
    @Nonnull
    private static CooldownView ofRow(CooldownPool pool, int row, long tick, int tps)
    {
        pool.refresh(row, tick, tps);

        long period;
        if (pool.locked(row)) period = (long) (pool.durationSeconds(row) * tps);
        else if (pool.charges(row) > 0) period = pool.betweenTicks(row);
        else return READY;

        long remaining = pool.remaining(row, tick);
        if (remaining <= 0L) return READY;

        // No authored length: draw a full sweep of whatever is left.
        return new CooldownView(remaining, period > 0L ? period : remaining);
    }

    @Nonnull
    private static CooldownView longer(CooldownView a, CooldownView b) {
        return b.remainingTicks > a.remainingTicks ? b : a;
    }
}
