package me.antir.abilityframework.builtin.ability3.core.query;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/** Targets the caster: {"Type": "Self"}. */
public class SelfQuery implements TargetQuery
{
    public static final BuilderCodec<SelfQuery> CODEC = BuilderCodec.builder(SelfQuery.class, SelfQuery::new).build();

    @Override
    public void gather(AbilityContext ctx)
    {
        ctx.addTarget(ctx.caster, null);
    }
}
