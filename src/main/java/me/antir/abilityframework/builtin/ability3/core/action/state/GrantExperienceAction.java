package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.util.AbilityProgression;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

/**
 * Grants ability XP to the caster — the running ability itself by default, or a named
 * one. Routed through AbilityExperienceEvent/AbilityLevelUpEvent like every grant, so
 * an OnKill/OnDealtDamage trigger plus this verb is a fully data-driven XP loop:
 *
 * <pre>
 * { "Type": "GrantExperience", "Amount": 25 }
 * { "Type": "GrantExperience", "Amount": 25, "Ability": "fireburst" }
 * </pre>
 */
public class GrantExperienceAction implements Action
{
    public static final BuilderCodec<GrantExperienceAction> CODEC = BuilderCodec.builder(GrantExperienceAction.class, GrantExperienceAction::new)
        .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC), (a, v) -> a.amount = v, a -> a.amount).add()
        .append(new KeyedCodec<>("Ability", Codec.STRING), (a, v) -> a.ability = v, a -> a.ability)
        .documentation("Recipient ability id; omitted = the ability running this action.").add()
        .build();

    private ScaledFloat amount;
    private String ability = "";

    @Override
    public void link(LinkContext ctx)
    {
        if (amount == null)
        {
            ctx.error("GrantExperience needs \"Amount\"");
            return;
        }
        amount.resolve(ctx, "Amount");
        // "@Param" recipients let a template point the grant at its own ProficiencyAbility.
        ability = ctx.resolveString(ability);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (amount == null) return;
        int amt = Math.round(ctx.scaled(amount));
        if (amt <= 0) return; // a 0/@XpPerHit-off grant is a no-op — don't fire XP events




        String targetId = ability == null || ability.isEmpty() ? ctx.program.id : ability;
        AbilityProgression.grantExperience(ctx.store, ctx.commandBuffer, ctx.caster, targetId, amt);
    }
}
