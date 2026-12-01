package me.antir.abilityframework.builtin.ability.data.marker;

import me.antir.abilityframework.builtin.ability.components.markers.DynamicMarkers;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.values.CastScratch;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nullable;

/**
 * The single entry point to place, lift, query and trigger authored marks, and the one place a
 * reaction runs. {@link #raise} costs a mask test until something on the entity asks for that signal.
 */
public final class Marks
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** How deep a reaction may cause another reaction; stops mutually-reflective marks looping. */
    private static final int MAX_DEPTH = 4;

    /** Per-thread because each world ticks on its own thread. */
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private Marks() {}

    // ======================== PLACING ========================
    /**
     * Places or refreshes a mark.
     *
     * @param duration seconds override; negative takes the definition's own
     * @param uses reaction budget override; negative takes the definition's own
     * @param level   the applying cast's level, which the reaction's formulas resolve against
     * @param ability the interned placing ability, or 0; read only by {@code MarkFocus}
     * @param values  data in the definition's slot order, or null for its defaults
     * @return the row index, or -1 when there was nothing to mark
     */
    public static int apply(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> target,
                            long tick, int tps, int markerId, @Nullable MarkerDef def,
                            float duration, int uses, int level, int ability,
                            @Nullable Ref<EntityStore> source, @Nullable float[] values)
    {
        if (target == null || !target.isValid() || markerId < 0) return -1;

        float lifetime = duration >= 0.0f ? duration : (def != null ? def.duration() : 0.0f);
        int budget = uses >= 0 ? uses : (def != null ? def.uses() : DynamicMarkers.UNLIMITED);
        long until = lifetime > 0.0f ? tick + Math.max(1L, (long) Math.ceil(lifetime * Math.max(1, tps))) : 0L;

        DynamicMarkers marks = PendingAttach.attach(access, target, DynamicMarkers.getComponentType(), DynamicMarkers::new, tick);
        if (marks == null) return -1;

        marks.stampClock(tick, tps);
        return marks.put(markerId, def, until, budget, level, ability, source, values);
    }

    /** Lifts a mark; silent when absent. */
    public static boolean remove(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> target, long tick, int markerId)
    {
        if (target == null || !target.isValid()) return false;
        DynamicMarkers marks = PendingAttach.find(access, target, DynamicMarkers.getComponentType(), tick);
        return marks != null && marks.remove(markerId);
    }

    /** What {@code Marker.<Id>} reads: uses left, 1 for a present unlimited mark, 0 for an absent one. */
    public static float strength(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, int markerId, long tick)
    {
        if (ref == null || !ref.isValid()) return 0.0f;
        DynamicMarkers marks = PendingAttach.find(access, ref, DynamicMarkers.getComponentType(), tick);
        return marks == null ? 0.0f : marks.strength(markerId, tick);
    }

    /**
     * Whether anything on this entity would react to a signal, asked before building one. Bridges
     * allocate a fresh signal per raise rather than reuse one on the system: a damaging reaction
     * re-enters the same system and would overwrite the outer numbers.
     */
    public static boolean listens(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> carrier,
                                  long tick, int tps, int signalId)
    {
        if (carrier == null || !carrier.isValid()) return false;
        DynamicMarkers marks = PendingAttach.find(access, carrier, DynamicMarkers.getComponentType(), tick);
        if (marks == null) return false;

        // Link before reading the mask: the mask is built from the linked definitions.
        marks.linkIfStale(tick, tps);
        return marks.reactsTo(signalId);
    }

    public static boolean has(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, int markerId, long tick) {
        return strength(access, ref, markerId, tick) > 0.0f;
    }

    // ======================== REACTING ========================
    /**
     * Runs every mark on an entity that reacts to this signal, in row order, sharing one signal the
     * raiser reads back. Reacting ids are snapshot first and re-found by id, because reactions can
     * remove rows.
     *
     * @return true when at least one reaction ran
     */
    public static boolean raise(CommandBuffer<EntityStore> commands, @Nullable Ref<EntityStore> carrier,
                                long tick, int tps, MarkerSignal.Signal signal)
    {
        if (carrier == null || !carrier.isValid()) return false;

        DynamicMarkers marks = PendingAttach.find(commands, carrier, DynamicMarkers.getComponentType(), tick);
        if (marks == null) return false;

        marks.linkIfStale(tick, tps);
        if (!marks.reactsTo(signal.id)) return false;

        int[] depth = DEPTH.get();
        if (depth[0] >= MAX_DEPTH)
        {
            LOGGER.atWarning().log("marker: reaction chain reached depth %d on signal '%s'; the rest is"
                + " dropped. Two marks are probably reacting to each other", MAX_DEPTH, MarkerSignal.nameOf(signal.id));
            return false;
        }

        int[] reacting = collect(marks, signal.id);
        if (reacting.length == 0) return false;

        boolean ran = false;
        depth[0]++;
        try
        {
            for (int markerId : reacting)
            {
                int index = marks.indexOf(markerId, tick);
                if (index < 0) continue;

                MarkerDef def = marks.defAt(index);
                Program reaction = def != null ? def.reactionTo(signal.id) : null;
                if (reaction == null || reaction.isEmpty()) continue;

                ran |= run(commands, carrier, marks, index, markerId, def, reaction, tick, tps, signal);
            }
        }
        finally
        {
            depth[0]--;
        }
        return ran;
    }

    private static int[] collect(DynamicMarkers marks, int signalId)
    {
        int found = 0;
        int[] ids = new int[marks.count()];
        for (int i = 0; i < marks.count(); i++)
        {
            MarkerDef def = marks.defAt(i);
            if (def != null && def.reactionTo(signalId) != null) ids[found++] = marks.defIdAt(i);
        }
        return found == ids.length ? ids : java.util.Arrays.copyOf(ids, found);
    }

    /**
     * Runs one mark's reaction as an ordinary cast: caster is the carrier, target is the signal's other
     * side, level is the one the mark was applied at.
     *
     * @return true when the reaction ran to completion
     */
    private static boolean run(CommandBuffer<EntityStore> commands, Ref<EntityStore> carrier,
                               DynamicMarkers marks, int index, int markerId, MarkerDef def,
                               Program reaction, long tick, int tps, MarkerSignal.Signal signal)
    {
        AbilityCast cast = new AbilityCast();
        cast.program = reaction;
        cast.abilityId = reaction.abilityId();
        cast.moveIndex = -1;
        cast.level = marks.levelAt(index);
        cast.slot = -1;
        cast.startTick = tick;
        cast.bindKeys(reaction.declaredKeys());
        cast.scratch = CastScratch.allocate(reaction.castValueCount());
        seed(marks, index, def, reaction, cast);

        cast.duration.restart(cast.castId, tick);

        AbilityContext ctx = new AbilityContext(commands, carrier, cast,
            commands.getComponent(carrier, ValueOverridesComponent.getComponentType()), tick, tps);
        ctx.seedTarget(signal.other);
        ctx.withSignal(signal);

        CastScratch.fill(ctx, reaction.castValues(), tick);

        if (AbilitySystems.run(ctx, reaction, 0))
        {
            // The compiler should refuse parking instructions in reactions; nothing would resume this.
            LOGGER.atWarning().log("marker '%s': its reaction parked, which a reaction cannot do; it is"
                + " dropped", def.name());
            return false;
        }

        // A reaction that stopped itself (a failed Require) spends no use and writes nothing back.
        if (ctx.isStopped()) return false;

        writeBack(marks, markerId, def, reaction, cast, tick);
        spend(marks, markerId, tick);
        return true;
    }

    /** Copies the row's numbers into the reaction's cast slots, so it reads them as {@code $Name}. */
    private static void seed(DynamicMarkers marks, int index, MarkerDef def, Program reaction, AbilityCast cast)
    {
        for (int slot = 0; slot < def.dataCount(); slot++)
        {
            int castSlot = reaction.declaredKeys().slotOf(def.dataKeyAt(slot));
            if (castSlot < 0) continue;

            float value = marks.dataAt(index, slot);
            cast.base[castSlot] = value;
            cast.data[castSlot] = value;
        }
    }

    /**
     * Copies the reaction's data writes back onto the mark (how stacking marks are authored). Re-found
     * by id: the reaction may have swap-removed rows.
     */
    private static void writeBack(DynamicMarkers marks, int markerId, MarkerDef def, Program reaction,
                                  AbilityCast cast, long tick)
    {
        if (def.dataCount() == 0) return;

        int index = marks.indexOf(markerId, tick);
        if (index < 0) return;

        for (int slot = 0; slot < def.dataCount(); slot++)
        {
            int castSlot = reaction.declaredKeys().slotOf(def.dataKeyAt(slot));
            if (castSlot >= 0) marks.setData(index, slot, cast.data[castSlot]);
        }
    }

    /** Spends one use, removing the mark when it runs out. */
    private static void spend(DynamicMarkers marks, int markerId, long tick)
    {
        int index = marks.indexOf(markerId, tick);
        if (index >= 0) marks.spend(index);
    }
}
