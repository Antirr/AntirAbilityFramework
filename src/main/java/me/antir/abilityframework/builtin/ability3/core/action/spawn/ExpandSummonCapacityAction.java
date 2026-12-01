package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import me.antir.abilityframework.builtin.ability3.component.construct.SummonCapacity;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Raises the caster's per-ability summon capacity (see {@link SummonCapacity}) — the "this summon
 * type can hold more" unlock. Authored into whatever ability/effect should grant the expansion
 * (a talent, a repeat-tame reward, a consumable); this action is only the mechanism.
 *
 * <pre>
 * { "Type": "ExpandSummonCapacity", "Ability": "summon_wolf", "Amount": 1, "Max": 4 }
 * </pre>
 *
 * <p>{@code Ability} omitted targets the running ability itself. {@code Max} (≤ 0 = unbounded) caps
 * the total bonus so repeat grants can't grow without limit. The summonable must opt in via
 * {@code "Expandable": true} on its {@code SummonNpc} for the bonus to actually lift its cap.
 */
public class ExpandSummonCapacityAction implements Action
{
    public static final BuilderCodec<ExpandSummonCapacityAction> CODEC =
        BuilderCodec.builder(ExpandSummonCapacityAction.class, ExpandSummonCapacityAction::new)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (a, v) -> a.ability = v, a -> a.ability)
            .documentation("Target summon ability id; omit to expand the ability running this action.").add()
            .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC), (a, v) -> a.amount = v != null ? v : ScaledFloat.of(1), a -> a.amount)
            .documentation("Extra simultaneous summons to unlock (may be negative to revoke).").add()
            .append(new KeyedCodec<>("Max", ScaledFloat.CODEC), (a, v) -> a.max = v != null ? v : ScaledFloat.of(0), a -> a.max)
            .documentation("Ceiling on the accumulated bonus; 0 = unbounded.").add()
            .build();

    private String ability = "";
    private ScaledFloat amount = ScaledFloat.of(1);
    private ScaledFloat max = ScaledFloat.of(0);

    @Override
    public void link(LinkContext ctx)
    {
        amount.resolve(ctx, "Amount");
        max.resolve(ctx, "Max");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        int amount = (int) Math.round(this.amount.value(ctx));
        int max = (int) Math.round(this.max.value(ctx));
        String target = ability != null && !ability.isEmpty() ? ability : ctx.program.id;

        SummonCapacity capacity = ctx.ensureComponent(ctx.caster, SummonCapacity.getComponentType());
        int total = capacity.expand(target, amount, max);

        PlayerRef player = ctx.commandBuffer.getComponent(ctx.caster, PlayerRef.getComponentType());
        if (player != null)
            player.sendMessage(Message.raw("Summon capacity for " + target + " is now +" + total + "."));
    }
}
