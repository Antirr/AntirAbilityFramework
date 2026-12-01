package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;

/**
 * Unconditionally FAILS the current cast (fatal): the interpreter aborts the rest of the
 * payload, the move's OnFail handler runs, and a Chargeable's charge bank is kept. Drop it in
 * a branch or a ForEachTarget {@code OnFail} to fail on a miss; the guard actions (Flag, Stat,
 * Query, ...) are the self-checking forms and {@link OptionalAction} scopes a failure so only its own block stops.
 *
 * <p>JSON: {@code {"Type": "Fail"}}
 */
public class FailAction implements Action
{
    public static final BuilderCodec<FailAction> CODEC =
        BuilderCodec.builder(FailAction.class, FailAction::new).build();

    @Override
    public void execute(AbilityContext ctx)
    {
        ctx.fail(FailReason.EXPLICIT, "Fail");
    }
}
