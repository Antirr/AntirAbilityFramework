package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.component.resource.CastHitRegistry;

/**
 * Self-guarding per-cast hit claim: passes (and CLAIMS the slot) only the FIRST time the
 * current cast strikes the current target, and aborts every repeat. The mutation IS the
 * check, so this is NOT a pure guard — never probe it via If/Not; wrap the once-only
 * block in Optional so the repeat-abort stays contained:
 *
 * <pre>{ "Type": "Optional", "Actions": [ { "Type": "OncePerCast" }, ...per-hit effects... ] }</pre>
 *
 * Gates a projectile's OnHitEntity so a multi-slash cast (a Dismantle cross/grid share one
 * castId across every slash) hits each entity exactly once — no stacked damage, no
 * duplicate knockback. No target, or an unseeded cast (castId 0), passes through.
 */
public class OncePerCastAction implements Action
{
    public static final BuilderCodec<OncePerCastAction> CODEC =
        BuilderCodec.builder(OncePerCastAction.class, OncePerCastAction::new).build();

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.targetCount == 0 || ctx.castId == 0L) return;
        CastHitRegistry registry = ctx.store.getResource(CastHitRegistry.getResourceType());
        if (!registry.firstHit(ctx.castId, ctx.targets[0].getIndex()))
            ctx.fail(FailReason.ALREADY_RUN, "OncePerCast");
    }
}
