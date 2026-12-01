package me.antir.abilityframework.builtin.ability3.integration;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityModifiers;
import me.antir.abilityframework.builtin.titles.data.effect.ITitleEffect;
import me.antir.abilityframework.builtin.titles.data.effect.TitleEffectContext;

import javax.annotation.Nonnull;

/**
 * Title effect granting an ability-framework talent/modifier while the title is held
 * (as a PassiveEffect) or equipped (as an ActiveEffect). Grants are source-keyed by
 * title id, so a trait or skill node granting the same modifier survives this title's
 * removal; ability slots and loadouts are never touched (variants recompile lazily on
 * the next cast).
 *
 * <p>JSON example:
 * <pre>{@code {"Type": "AbilityModifier", "ModifierId": "pyromaniac"}}</pre>
 */
public class TitleAbilityModifierEffect implements ITitleEffect
{
    public static final BuilderCodec<TitleAbilityModifierEffect> CODEC;

    private String modifierId = "";

    @Override
    public void apply(@Nonnull TitleEffectContext ctx)
    {
        if (modifierId.isEmpty()) return;
        AbilityBooks.ensureModifiers(ctx.store, ctx.ref).learnModifier(modifierId, sourceKey(ctx));
    }

    @Override
    public void remove(@Nonnull TitleEffectContext ctx)
    {
        if (modifierId.isEmpty()) return;
        AbilityModifiers ledger = AbilityBooks.modifiers(ctx.store, ctx.ref);
        if (ledger != null)
        {
            ledger.unlearnModifier(modifierId, sourceKey(ctx));
        }
    }

    @Override
    public String getDescription()
    {
        return "Ability modifier: " + modifierId;
    }

    private String sourceKey(@Nonnull TitleEffectContext ctx)
    {
        return "title:" + ctx.title.getId();
    }

    static
    {
        CODEC = BuilderCodec.builder(TitleAbilityModifierEffect.class, TitleAbilityModifierEffect::new)
                .append(new KeyedCodec<>("ModifierId", Codec.STRING),
                        (e, v) -> e.modifierId = v != null ? v : "", e -> e.modifierId).add()
                .build();
    }
}
