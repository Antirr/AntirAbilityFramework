package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.ResolvedSlots;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.debug.CastTrace;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Combo = inline next-hints (moves-runners-dispatch design 6.3). A stage's cast writes
 * {@code (nextRef, expiry, expectedBase)} onto the slot it was pressed from; the next
 * press within the window chains, anything else falls back to the base. Replaces
 * ComboState, the modulo cycling, and the press-time window check.
 */
public final class ComboHints
{
    private ComboHints() {}

    /** The stage's on-cast hint write: chains the pressing slot to the next stage. */
    public static void write(AbilityContext ctx, AbilityProgram program, AbilityProgram.Move stage)
    {
        if (stage.nextMoveIndex < 0 || stage.nextWindowSeconds == null) return;
        int ordinal = ctx.pressOrdinal >= 0 ? ctx.pressOrdinal : SlotRegistry.FOCUS;
        ResolvedSlots slots = obtain(ctx);
        long expiry = ctx.tick() + ctx.secondsToTicks(stage.nextWindowSeconds.get(ctx.level));
        int nextRef = AbilityProgram.encodeMoveRef(program.timeline[stage.nextMoveIndex]);
        // expectedBase = the chain's entry stage: the hint only fires while the slot
        // still opens this ability's combo (a bind override silently invalidates).
        slots.writeHint(ordinal, program, AbilityProgram.encodeMoveRef(program.timeline[0]), nextRef, expiry);
        if (CastTrace.active())
            CastTrace.log(ctx.commandBuffer, ctx.caster,
                "combo hint: " + SlotRegistry.name(ordinal) + " -> stage " + stage.nextMoveIndex
                    + String.format(" for %.2fs", stage.nextWindowSeconds.get(ctx.level)));
    }

    /** The press-side read: the hinted stage when live, else the base stage. */
    public static AbilityProgram.Move resolveStage(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                                   AbilityProgram program, int ordinal, long tick)
    {
        AbilityProgram.Move base = program.timeline[0];
        ResolvedSlots slots = commandBuffer.getComponent(caster, ResolvedSlots.getComponentType());
        if (slots == null) return base;
        AbilityProgram.Move hinted = slots.takeHint(ordinal >= 0 ? ordinal : SlotRegistry.FOCUS,
            program, AbilityProgram.encodeMoveRef(base), tick);
        if (hinted != null && CastTrace.active())
            CastTrace.log(commandBuffer, caster,
                "combo chained: " + program.id + " stage " + hinted.index);
        return hinted != null ? hinted : base;
    }

    /**
     * The caster's ResolvedSlots, created on first write and cached on the context so
     * several writes in one Execute share a single pending instance (the MoveBar
     * double-add lesson).
     */
    public static ResolvedSlots obtain(AbilityContext ctx)
    {
        if (ctx.resolvedSlots != null) return ctx.resolvedSlots;
        ResolvedSlots slots = ctx.commandBuffer.getComponent(ctx.caster, ResolvedSlots.getComponentType());
        if (slots == null)
        {
            slots = new ResolvedSlots();
            ctx.commandBuffer.addComponent(ctx.caster, ResolvedSlots.getComponentType(), slots);
        }
        ctx.resolvedSlots = slots;
        return slots;
    }
}
