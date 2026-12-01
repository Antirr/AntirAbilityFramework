package me.antir.abilityframework.builtin.ability3.data.cost;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Requires an {@link AbilityData} flag on the caster: {@code {"Type": "Flag", "Flag": "BlackFlashPrimed"}}.
 * Affordability = the flag is set; spending clears it, so one SetFlag affords one cast. Being an
 * {@link IAbilityCost} (rather than a HasFlag/ClearFlag pair) puts the requirement in the HUD cost
 * preview and lets it ride in a multi-cost {@code "Costs"} gate's all-or-nothing check.
 * Non-scalar — {@link #effectiveAmount} stays 0.
 */
public class FlagCost implements IAbilityCost
{
    public static final BuilderCodec<FlagCost> CODEC = BuilderCodec.builder(FlagCost.class, FlagCost::new)
        .append(new KeyedCodec<>("Flag", Codec.STRING, true), (c, v) -> c.flag = v, c -> c.flag).add()
        .build();

    private String flag = "";
    private transient int keyIndex;

    public FlagCost() {}

    public FlagCost(String flag) {
        this.flag = flag != null ? flag : "";
    }

    /** The flag this cost consumes (UI needs the identity). */
    public String flagName() {
        return flag;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (flag.isEmpty()) ctx.error("Flag cost is missing its \"Flag\"");
        else keyIndex = DataKeys.intern(flag);
    }

    @Override
    public boolean canAfford(AbilityContext ctx) {
        return AbilityData.hasFlag(ctx.commandBuffer, ctx.caster, keyIndex);
    }

    @Override
    public void spend(AbilityContext ctx)
    {
        AbilityData store = ctx.commandBuffer.getComponent(ctx.caster, AbilityData.getComponentType());
        if (store != null) store.clearFlag(keyIndex);
    }
}
