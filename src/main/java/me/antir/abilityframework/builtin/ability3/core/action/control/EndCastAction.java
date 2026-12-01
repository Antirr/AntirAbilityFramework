package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.cast.CastOps;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Ends the caster's running cast/channel from inside the program — e.g. a channel
 * pulse that can no longer afford its cost. Complete=true (default) finishes the
 * timeline normally (Execute + Recovery still run); false drops the runner outright.
 * Targets the runner this list is a wake of when there is one, else the Cast-lane
 * runner (the legacy "THE active cast").
 */
public class EndCastAction implements Action
{
    public static final BuilderCodec<EndCastAction> CODEC = BuilderCodec.builder(EndCastAction.class, EndCastAction::new)
        .append(new KeyedCodec<>("Complete", Codec.BOOLEAN), (a, v) -> a.complete = v, a -> a.complete).add()
        .build();

    private boolean complete = true;

    public EndCastAction() {}

    public EndCastAction(boolean complete)
    {
        this.complete = complete;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // Inside a CAST's own wake, that cast is the target. This is the common case now: the
        // timeline is a CastState entry, so "end the cast I am part of" resolves without a lane
        // lookup at all.
        if (ctx.cast != null && !ctx.cast.isEnding())
        {
            endCast(ctx, ctx.caster, ctx.cast, true);
            return;
        }
        // Inside a runner's wake; a FOREIGN (victim-side) runner lives on ctx.self.
        Runner target = ctx.runner != null && !ctx.runner.isEnding() ? ctx.runner : null;
        Ref<EntityStore> owner =
            target != null && (target.flags & Runner.FLAG_FOREIGN) != 0 && ctx.self != null ? ctx.self : ctx.caster;
        if (target != null)
        {
            endRunner(ctx, owner, target, true);
            return;
        }
        // Outside any wake: the legacy "THE active cast" — the Cast lane, checked in CastState
        // first because that is where a timeline now lives.
        CastState casts = ctx.commandBuffer.getComponent(owner, CastState.getComponentType());
        Cast cast = casts != null ? casts.inLane(Lanes.CAST) : null;
        if (cast != null)
        {
            endCast(ctx, owner, cast, false);
            return;
        }
        Runners comp = ctx.commandBuffer.getComponent(owner, Runners.getComponentType());
        Runner runner = comp != null ? comp.inLane(Lanes.CAST) : null;
        if (runner != null) endRunner(ctx, owner, runner, false);
    }

    private void endCast(AbilityContext ctx, Ref<EntityStore> owner, Cast target, boolean ownWake)
    {
        if (complete)
        {
            target.endTick = ctx.tick(); // completes on the next cast tick
            return;
        }
        if (ownWake)
        {
            // Inside our own wake: an immediate teardown would release the entry mid-execution —
            // defer the drop one tick instead.
            target.flags |= Cast.FLAG_ABANDON;
            target.endTick = ctx.tick();
            return;
        }
        CastState comp = ctx.commandBuffer.getComponent(owner, CastState.getComponentType());
        if (comp != null) CastOps.end(ctx.store, ctx.commandBuffer, owner, comp, target, RunnerOps.END_ABANDON);
    }

    private void endRunner(AbilityContext ctx, Ref<EntityStore> owner, Runner target, boolean ownWake)
    {
        if (complete)
        {
            target.endTick = ctx.tick();
            return;
        }
        if (ownWake)
        {
            target.flags |= Runner.FLAG_ABANDON;
            target.endTick = ctx.tick();
            return;
        }
        Runners comp = ctx.commandBuffer.getComponent(owner, Runners.getComponentType());
        if (comp != null) RunnerOps.end(ctx.store, ctx.commandBuffer, owner, comp, target, RunnerOps.END_ABANDON);
    }
}
