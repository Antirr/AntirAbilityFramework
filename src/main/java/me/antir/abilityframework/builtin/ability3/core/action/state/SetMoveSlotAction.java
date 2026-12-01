package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.ResolvedSlots;
import me.antir.abilityframework.builtin.ability3.core.dispatch.ComboHints;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.debug.CastTrace;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

import java.util.function.Supplier;

/**
 * Rewrites the caster's slot overrides from inside a move — the swap verb of the moves
 * design: a successful Grab swaps Primary to Launch, its Release swaps everything back.
 * <pre>
 * {"Type": "SetMoveSlot", "Slot": "Primary", "Move": "Launch"}   // override a slot
 * {"Type": "ResetMoveSlot", "Slot": "Primary"}                    // back to the default
 * {"Type": "ResetMoveBar"}                                        // clear every override
 * </pre>
 * Overrides live on {@link ResolvedSlots} (the MoveBar heritage), belong to the RUNNING
 * ability and evaporate when a different ability dispatches; a stale override self-heals
 * at press time on a variant/unlock mismatch (AbilityActivator.resolveMove).
 * O(1) array writes.
 */
public class SetMoveSlotAction implements Action
{
    private enum Mode
    {
        SET,
        RESET,
        RESET_ALL
    }

    public static final BuilderCodec<SetMoveSlotAction> SET_CODEC = codec(Mode.SET);
    public static final BuilderCodec<SetMoveSlotAction> RESET_CODEC = codec(Mode.RESET);
    public static final BuilderCodec<SetMoveSlotAction> RESET_ALL_CODEC = codec(Mode.RESET_ALL);

    private static BuilderCodec<SetMoveSlotAction> codec(Mode mode)
    {
        Supplier<SetMoveSlotAction> supplier = () -> new SetMoveSlotAction(mode);
        return BuilderCodec.builder(SetMoveSlotAction.class, supplier::get)
            .append(new KeyedCodec<>("Slot", Codec.STRING), (a, v) -> a.slot = v != null ? v : "", a -> a.slot).add()
            .append(new KeyedCodec<>("Move", Codec.STRING), (a, v) -> a.move = v != null ? v : "", a -> a.move).add()
            .build();
    }

    private final Mode mode;
    private String slot = "";
    private String move = "";

    // Lazy per-program name resolution (this action belongs to ONE compiled program;
    // variants clone their own instances): after the first execute, swaps are pure int
    // writes — no string compares on the press path. Cross-world races are benign
    // (idempotent same-value writes).
    private transient AbilityProgram resolvedFor;
    private transient int resolvedBind = -1;
    private transient int resolvedMove = -1;

    public SetMoveSlotAction(Mode mode)
    {
        this.mode = mode;
    }

    /** Code-authoring: {@code SetMoveSlotAction.set("Primary", "Launch")} (the "SetMoveSlot" action). */
    public static SetMoveSlotAction set(String slot, String move)
    {
        SetMoveSlotAction a = new SetMoveSlotAction(Mode.SET);
        a.slot = slot != null ? slot : "";
        a.move = move != null ? move : "";
        return a;
    }

    /** Code-authoring: the "ResetMoveBar" action (clears all move-slot overrides). */
    public static SetMoveSlotAction resetAll()
    {
        return new SetMoveSlotAction(Mode.RESET_ALL);
    }

    private void resolveOnce(AbilityProgram program)
    {
        if (resolvedFor == program) return;
        resolvedBind = slot.isEmpty() ? -1 : program.bindIndex(slot);
        AbilityProgram.Move target = move.isEmpty() ? null : program.move(move);
        resolvedMove = target != null ? target.index : -1;
        resolvedFor = program;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (mode != Mode.RESET_ALL && slot.isEmpty()) ctx.error("missing \"Slot\"");
        if (mode == Mode.SET && move.isEmpty()) ctx.error("missing \"Move\"");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        AbilityProgram program = ctx.program;
        if (program == null || !program.hasMoves()) return;
        // RESET modes never allocate — nothing to clear when no component exists.
        ResolvedSlots slots = mode == Mode.SET
            ? ComboHints.obtain(ctx)
            : (ctx.resolvedSlots != null ? ctx.resolvedSlots
                : ctx.commandBuffer.getComponent(ctx.caster, ResolvedSlots.getComponentType()));
        if (slots == null) return;
        boolean trace = CastTrace.active();
        if (mode == Mode.RESET_ALL)
        {
            slots.clearAllOverrides();
            if (trace) CastTrace.log(ctx.commandBuffer, ctx.caster,
                "overrides reset (all) for " + program.id);
            return;
        }
        resolveOnce(program);
        if (resolvedBind < 0) return; // no move ever declared this Slot — nothing to point at
        if (mode == Mode.RESET)
        {
            slots.clearOverride(program, resolvedBind);
            if (trace) CastTrace.log(ctx.commandBuffer, ctx.caster,
                "override reset: " + slot + " back to defaults (" + program.id + ")");
            return;
        }
        if (resolvedMove < 0) return;
        slots.setOverride(program, resolvedBind, resolvedMove);
        if (trace) CastTrace.log(ctx.commandBuffer, ctx.caster,
            "override set: " + slot + " -> " + program.id + "/" + move);
    }
}
