package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.component.ResolvedSlots;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Changes which ability the caster's {@link AbilityLoadout} has SELECTED (highlighted) in its
 * active bar — the cross-ability move-bar swap that {@link SetMoveSlotAction} cannot express
 * (overrides live on {@link ResolvedSlots} and belong to ONE
 * program). Where {@code SetMoveSlot} re-points a slot to another move of the <i>same</i> ability,
 * {@code SelectAbility} re-points the whole move bar at a <i>different</i> selected ability, so its
 * Primary/Secondary moves drive the physical Primary/Secondary buttons ({@code CastMove} reads
 * {@link AbilityLoadout#selectedAbilityId}).
 *
 * <p>The canonical user is a self-selecting Grab: on a successful grab the Grab ability runs
 * {@code SelectAbility Self} so Primary/Secondary become its Throw/Hold; its Throw/Release then run
 * {@code SelectAbility Ability:<combat ability>} to hand the bar back to the melee combo.
 *
 * <pre>
 * {"Type": "SelectAbility", "Self": true}                 // select the running ability
 * {"Type": "SelectAbility", "Ability": "combat_combo"}    // select a named ability
 * </pre>
 *
 * <p>Only an ability that occupies a slot in the ACTIVE bar can be selected (the highlight is a
 * slot index); a target that isn't slotted is a silent no-op. O(bar-capacity) id compares — a
 * handful of slots — and a single component-value write, safe from the action VM.
 *
 * <p>Ids compare case-INSENSITIVELY, as everywhere else ids are matched ({@code AbilitySlots.slotOf},
 * {@code hasAbility}). A case-sensitive compare here made a hand-off silently no-op when the authored
 * spelling differed from the registered one ({@code "combat_combo"} vs the slotted {@code Combat_Combo}),
 * which strands a self-selecting Grab's Throw/Hold on Primary/Secondary forever — the failure looks
 * like the grab, not like the selection, so it must not be possible to write.
 */
public class SelectAbilityAction implements Action
{
    public static final BuilderCodec<SelectAbilityAction> CODEC = BuilderCodec.builder(
            SelectAbilityAction.class, SelectAbilityAction::new)
        .append(new KeyedCodec<>("Ability", Codec.STRING), (a, v) -> a.ability = v != null ? v : "", a -> a.ability)
        .documentation("Ability id to select in the active bar; omit and set Self:true to select the running ability.").add()
        .<Boolean>append(new KeyedCodec<>("Self", Codec.BOOLEAN), (a, v) -> a.self = v != null && v, a -> a.self)
        .documentation("Select the ability that is currently running this action (ignores Ability).").add()
        .append(new KeyedCodec<>("Bar", Codec.STRING), (a, v) -> a.bar = v != null ? v : "", a -> a.bar)
        .documentation("Bar name to change the selection of, instead of the active bar — for a control bar "
                + "(e.g. \"Combat\") read by a bar-addressed CastMove while a different bar is active. Empty = active bar.").add()
        .build();

    private String ability = "";
    private boolean self;
    private String bar = "";

    @Override
    public void link(LinkContext ctx)
    {
        if (!self && ability.isEmpty()) ctx.error("SelectAbility needs \"Ability\" or \"Self\": true");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        AbilityLoadout loadout = ctx.commandBuffer.getComponent(ctx.caster, AbilityLoadout.getComponentType());
        if (loadout == null) return;
        String target = self ? (ctx.program != null ? ctx.program.id : "") : ability;
        if (target.isEmpty()) return;


        if (!bar.isEmpty())
        {
            int barIndex = loadout.barIndexByName(bar);
            if (barIndex < 0) return; // unknown bar — nothing to select
            int capacity = loadout.bar(barIndex).capacity();
            for (int i = 0; i < capacity; i++)
            {
                if (target.equalsIgnoreCase(loadout.abilityIdAtSlot(ctx.commandBuffer, ctx.caster, bar, i)))
                {
                    loadout.setHighlight(bar, i);
                    return;
                }
            }
            return; // not slotted in the named bar — silent no-op
        }
        int active = loadout.activeBarIndex();
        int capacity = loadout.bar(active).capacity();
        for (int i = 0; i < capacity; i++)
        {
            if (target.equalsIgnoreCase(loadout.abilityIdAtSlot(ctx.commandBuffer, ctx.caster, i)))
            {
                loadout.setHighlight(i);
                return;
            }
        }
        // Not slotted in the active bar — nothing to select (silent no-op).
    }
}
