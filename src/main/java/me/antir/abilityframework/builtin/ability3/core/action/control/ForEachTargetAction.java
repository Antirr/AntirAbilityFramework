package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.core.query.TargetQuery;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Runs a target query, then the child actions against the populated target buffer
 * (one query gathers, every child action consumes — design doc 8.6/9).
 */
public class ForEachTargetAction implements Action
{
    public static final BuilderCodec<ForEachTargetAction> CODEC = BuilderCodec.builder(ForEachTargetAction.class, ForEachTargetAction::new)
        .append(new KeyedCodec<>("Query", AbilityRegistries.QUERIES, true), (a, v) -> a.query = v, a -> a.query).add()
        .append(new KeyedCodec<>("Actions", ActionList.CODEC), (a, v) -> a.actions = v, a -> a.actions).add()
        .append(new KeyedCodec<>("OnFail", ActionList.CODEC), (a, v) -> a.onFail = v, a -> a.onFail)
        .documentation("The query's failure branch — runs (with an empty target buffer) when it matched nobody. "
                + "Put a Fail here to abort the cast on a miss (the required-target pattern); otherwise the cast continues.").add()
        .append(new KeyedCodec<>("Stagger", ScaledFloat.CODEC), (a, v) -> a.stagger = v, a -> a.stagger)
        .documentation("Seconds between per-target runs: target N fires the Actions at N * Stagger with a "
                + "single-target buffer (ArcaneVolley's shape, formalized — moves-runners-dispatch design 4.1). "
                + "Dead targets are skipped on fire.").add()
        .build();

    private TargetQuery query;
    private ActionList actions = ActionList.EMPTY;
    private ActionList onFail = ActionList.EMPTY;
    private ScaledFloat stagger;

    public ForEachTargetAction() {}

    public ForEachTargetAction(TargetQuery query, Action... actions)
    {
        this.query = query;
        this.actions = ActionList.of(actions);
    }

    /** Failure branch: actions run when the query matched nobody (the JSON "OnFail" list). */
    public ForEachTargetAction onFail(Action... actions) { this.onFail = ActionList.of(actions); return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (query == null) ctx.error("ForEachTarget is missing its \"Query\"");
        else
        {
            ctx.push("Query");
            query.link(ctx);
            ctx.pop();
        }
        actions.link(ctx, "Actions");
        onFail.link(ctx, "OnFail");
        if (stagger != null)
        {
            stagger.resolve(ctx, "Stagger");
            stagger.validateRange(ctx, "Stagger", 0.0f, 60.0f);
        }
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        actions.compile(builder);
        onFail.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // The gather is scoped: the incoming buffer (e.g. a projectile's seeded
        // direct-hit victim) is restored afterwards so sibling actions still see it.
        AbilityContext.SavedTargets saved = ctx.saveTargets();

        ctx.clearTargets();
        if (query != null) query.gather(ctx);
        int staggerTicks = stagger != null ? ctx.secondsToTicks(ctx.scaled(stagger)) : 0;
        if (ctx.targetCount == 0) onFail.run(ctx);
        else if (staggerTicks <= 0) actions.run(ctx);
        else runStaggered(ctx, staggerTicks);

        ctx.restoreTargets(saved);
    }

    /**
     * Staggered mode: target 0 fires now, target N at N * Stagger via the timing wheel,
     * each with a single-target buffer. Wheel ops validate the target on fire (a dead
     * target's beat is skipped, the rest of the volley continues) — the existing
     * ForEachTarget capture semantics, time-displaced.
     */
    private void runStaggered(AbilityContext ctx, int staggerTicks)
    {
        int count = ctx.targetCount;
        @SuppressWarnings("unchecked")
        com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore>[] targets =
            java.util.Arrays.copyOf(ctx.targets, count);
        org.joml.Vector4d[] locations = new org.joml.Vector4d[count];
        for (int i = 0; i < count; i++)
            locations[i] = ctx.hasHitLocation[i] ? new org.joml.Vector4d(ctx.hitLocations[i]) : null;

        // First beat inline with the live context.
        ctx.clearTargets();
        ctx.addTarget(targets[0], locations[0]);
        actions.run(ctx);
        if (count == 1) return;

        AbilityScheduler scheduler =
            ctx.store.getResource(AbilityScheduler.getResourceType());
        AbilityProgram program = ctx.program;
        com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> caster = ctx.caster;
        com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> self = ctx.self;
        int level = ctx.level;
        int slot = ctx.slot;
        long castId = ctx.castId;
        float chargeFraction = ctx.chargeFraction;
        int chargeLevel = ctx.chargeLevel;
        boolean fromTrigger = ctx.fromTrigger;
        ActionList list = actions;
        for (int i = 1; i < count; i++)
        {
            var target = targets[i];
            var location = locations[i];
            scheduler.scheduleIn(ctx.tick(), i * staggerTicks, (store, commandBuffer, tick) ->
            {
                if (!caster.isValid() || target == null || !target.isValid()) return;
                var pool = store.getResource(AbilityContextPool.getResourceType());
                AbilityContext beat = pool.acquire();
                beat.begin(store, commandBuffer, caster, program, level, castId);
                beat.slot = slot;
                beat.chargeFraction = chargeFraction;
                beat.chargeLevel = chargeLevel;
                beat.fromTrigger = fromTrigger;
                if (self != null && self.isValid()) beat.self = self;
                beat.reseedRng(tick);
                try
                {
                    beat.addTarget(target, location);
                    list.run(beat);
                }
                finally
                {
                    pool.release(beat);
                }
            });
        }
    }
}
