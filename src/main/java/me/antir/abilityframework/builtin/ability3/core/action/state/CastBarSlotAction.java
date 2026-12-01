package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Casts whichever ability currently occupies a named bar SLOT — the action form of the
 * {@code CastAbilityAtSlot} interaction, so a slot's role can be fired from inside another
 * ability's program rather than only from an input binding.
 *
 * <p>Pairs with {@link SetBarSlotAction} to make a SELECTOR: one stable ability whose tap casts
 * the swappable role and whose hold opens a radial that re-slots it. The selector never needs to
 * know which ability is in there.
 *
 * <pre>{ "Type": "CastBarSlot", "Bar": "Combat", "Slot": 5 }</pre>
 *
 * <p>The cast goes through the normal activation funnel, so the SLOTTED ability's own cooldown,
 * charges and costs apply — not the selector's. That is the point when the swappable options are
 * meant to have separate pools. An empty or unknown slot is a silent no-op.
 *
 * <p>With the optional {@code "MoveSlot"} key the selector also honours the target's MOVE
 * dispatch: the target's moves bound to that input slot are resolved on variant bits + unlock
 * (never a guard or a cost — {@link AbilityActivator#resolveMove}), and the winner is cast
 * through {@code castMove} so its OWN cooldown and charges apply. Nothing resolving falls back
 * to the timeline, so the base ability keeps working unchanged.
 *
 * <pre>{ "Type": "CastBarSlot", "Bar": "Combat", "Slot": 5, "MoveSlot": "Ability2" }</pre>
 *
 * <p>This is what lets a talent inject a variant move (an airborne dash, say) that costs and
 * cools down independently of the base: resolution happens BEFORE the funnel, so a diverted
 * press never spends the base ability's charges — which branching inside {@code Execute}
 * cannot avoid, since {@code activate} spends charges before the payload runs.
 */
public class CastBarSlotAction implements Action
{
    public static final BuilderCodec<CastBarSlotAction> CODEC = BuilderCodec.builder(
            CastBarSlotAction.class, CastBarSlotAction::new)
        .append(new KeyedCodec<>("Bar", Codec.STRING), (a, v) -> a.bar = v != null ? v : "", a -> a.bar)
        .documentation("Name of the bar to read (e.g. \"Combat\").").add()
        .<Integer>append(new KeyedCodec<>("Slot", Codec.INTEGER), (a, v) -> a.slot = v != null ? v : -1, a -> a.slot)
        .documentation("Slot index within that bar; whatever ability sits there is cast.").add()
        .append(new KeyedCodec<>("MoveSlot", Codec.STRING), (a, v) -> a.moveSlot = v != null ? v : "", a -> a.moveSlot)
        .documentation("Input slot name (e.g. \"Ability2\") whose MOVES are resolved on the target before falling "
                + "back to its timeline; omit to always cast the timeline.").add()
        .build();

    private String bar = "";
    private int slot = -1;
    private String moveSlot = "";
    /** Interned {@link #moveSlot} ordinal, so no string touches the press path. */
    private int moveSlotOrdinal = SlotRegistry.NONE;

    @Override
    public void link(LinkContext ctx)
    {
        if (bar.isEmpty()) ctx.error("CastBarSlot needs \"Bar\"");
        if (slot < 0) ctx.error("CastBarSlot needs a non-negative \"Slot\"");
        moveSlotOrdinal = moveSlot.isEmpty() ? SlotRegistry.NONE : SlotRegistry.id(moveSlot);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        AbilityLoadout loadout = ctx.commandBuffer.getComponent(ctx.caster, AbilityLoadout.getComponentType());
        if (loadout == null) return;



        int barIndex = loadout.barIndexByName(bar);
        if (barIndex < 0) return;
        if (slot >= loadout.bar(barIndex).capacity()) return;

        String target = loadout.abilityIdAtSlot(ctx.commandBuffer, ctx.caster, bar, slot);
        if (target == null || target.isEmpty()) return;
        // Guard against a selector that somehow ended up slotted into the role it fires.
        if (ctx.program != null && target.equals(ctx.program.id)) return;

        if (moveSlotOrdinal != SlotRegistry.NONE)
        {
            AbilityProgram targetProgram = AbilityDefinitions.programFor(ctx.commandBuffer, ctx.caster, target);
            int targetSlot = AbilityBooks.slotOf(ctx.commandBuffer, ctx.caster, target);
            int move = AbilityActivator.resolveMoveAtOrdinal(ctx.store, ctx.commandBuffer, ctx.caster,
                targetProgram, targetSlot, moveSlotOrdinal);
            if (move >= 0)
            {
                AbilityActivator.castMove(ctx.store, ctx.commandBuffer, ctx.caster, target, move,
                    null, moveSlotOrdinal, -1.0f, AbilityActivator.Door.TRIGGER);
                return;
            }
        }

        AbilityActivator.activate(ctx.store, ctx.commandBuffer, ctx.caster, target,
            AbilityActivator.Door.TRIGGER, -1.0f, null);
    }
}
