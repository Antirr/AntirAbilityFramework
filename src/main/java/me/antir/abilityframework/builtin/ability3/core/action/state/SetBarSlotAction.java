package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Writes an ability into a named bar SLOT — the "rebind a role by re-slotting" verb the combat
 * control bar is designed around, but performed from an action instead of a menu.
 *
 * <p>This is what lets one stable ability act as a SELECTOR for a swappable role: a mobility
 * slot holds whichever dash the player picked, a radial's slices each re-slot it, and the input
 * bound to that slot keeps working without knowing what now occupies it. The selector itself is
 * never the thing being swapped, so it can always swap again — the failure mode of putting the
 * radial on the swappable ability, which replaces itself and loses the wheel.
 *
 * <pre>{ "Type": "SetBarSlot", "Bar": "Combat", "Slot": 5, "Ability": "Air_Dash" }
 * { "Type": "SetBarSlot", "Bar": "Combat", "Slot": 5, "Self": true }</pre>
 *
 * <p>Silent no-op when the bar is unknown, the slot is out of range, or the ability isn't in the
 * caster's book — a radial listing an unlearned option simply does nothing rather than clearing
 * the slot, so the role always keeps whatever valid ability it had.
 */
public class SetBarSlotAction implements Action
{
    public static final BuilderCodec<SetBarSlotAction> CODEC = BuilderCodec.builder(
            SetBarSlotAction.class, SetBarSlotAction::new)
        .append(new KeyedCodec<>("Bar", Codec.STRING), (a, v) -> a.bar = v != null ? v : "", a -> a.bar)
        .documentation("Name of the bar to write into (e.g. \"Combat\").").add()
        .<Integer>append(new KeyedCodec<>("Slot", Codec.INTEGER), (a, v) -> a.slot = v != null ? v : -1, a -> a.slot)
        .documentation("Slot index within that bar.").add()
        .append(new KeyedCodec<>("Ability", Codec.STRING), (a, v) -> a.ability = v != null ? v : "", a -> a.ability)
        .documentation("Ability id to place there; must be in the caster's book.").add()
        .<Boolean>append(new KeyedCodec<>("Self", Codec.BOOLEAN), (a, v) -> a.self = v != null && v, a -> a.self)
        .documentation("Place the ability currently running this action (ignores Ability).").add()
        .build();

    private String bar = "";
    private int slot = -1;
    private String ability = "";
    private boolean self;

    @Override
    public void link(LinkContext ctx)
    {
        if (bar.isEmpty()) ctx.error("SetBarSlot needs \"Bar\"");
        if (slot < 0) ctx.error("SetBarSlot needs a non-negative \"Slot\"");
        if (!self && ability.isEmpty()) ctx.error("SetBarSlot needs \"Ability\" or \"Self\": true");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        AbilityLoadout loadout = ctx.commandBuffer.getComponent(ctx.caster, AbilityLoadout.getComponentType());
        if (loadout == null) return;
        String target = self ? (ctx.program != null ? ctx.program.id : "") : ability;
        if (target.isEmpty()) return;

        int barIndex = loadout.barIndexByName(bar);
        if (barIndex < 0) return;
        if (slot >= loadout.bar(barIndex).capacity()) return;

        // Unlearned = leave the slot alone. Clearing it would strand the input bound to this
        // role with nothing to cast.
        int bookSlot = AbilityBooks.slotOf(ctx.commandBuffer, ctx.caster, target);
        if (bookSlot < 0) return;

        loadout.trySlot(ctx.commandBuffer, ctx.caster, barIndex, slot, bookSlot);
    }
}
