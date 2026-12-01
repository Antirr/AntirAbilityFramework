package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * The inverting guard: PROBES its inner guard action (which must be {@code sideEffectFree})
 * and fails when the inner guard PASSED — {@code {"Type": "Not", "Condition": {"Type":
 * "Flag", "Flag": "Domain"}}} passes only while the flag guard would abort. The probe
 * saves and restores {@code ctx.result}, so the inner guard's abort never escapes.
 */
public class NotGuard implements Action
{
    public static final BuilderCodec<NotGuard> CODEC = BuilderCodec.builder(NotGuard.class, NotGuard::new)
        .append(new KeyedCodec<>("Condition", AbilityRegistries.ACTIONS, true), (c, v) -> c.inner = v, c -> c.inner).add()
        .build();

    private Action inner;

    public NotGuard() {}

    /** Code-authoring: {@code new NotGuard(new FlagGuard("Domain"))}. */
    public NotGuard(Action inner) { this.inner = inner; }

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (inner == null)
        {
            ctx.error("Not guard is missing its \"Condition\"");
            return;
        }
        ctx.push("Condition");
        inner.link(ctx);
        if (!inner.sideEffectFree())
            ctx.error("Not can only probe a side-effect-free guard action");
        ctx.pop();
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        inner.compileChildren(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (inner == null) return;
        // An executing action always sees a healthy context (run() stops at the first failure),
        // so clearing IS the restore — and it drops the inner guard's classified reason too,
        // which would otherwise outlive the probe and mislabel a later fizzle.
        inner.execute(ctx);
        boolean passed = ctx.result == CastResult.OK;
        ctx.clearFailure(); // the probe never commits the inner abort
        if (passed) ctx.fail(FailReason.GUARD, "Not");
    }
}
