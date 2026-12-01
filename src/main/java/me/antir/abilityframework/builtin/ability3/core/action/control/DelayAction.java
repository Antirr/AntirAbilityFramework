package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;

/**
 * Runs child actions after a delay via the global timing wheel (design doc 6.3):
 * {"Type": "Delay", "Seconds": 0.3, "Actions": [...]}. Fire-and-forget: the delayed
 * list runs with the caster (if still alive) and an empty target buffer — queries
 * re-gather; this is deliberate, a 0.3s-old target snapshot is a stale aim. For
 * pausable construct timelines use the Sequencer, not this.
 */
public class DelayAction implements Action
{
    public static final BuilderCodec<DelayAction> CODEC = BuilderCodec.builder(DelayAction.class, DelayAction::new)
            .append(new com.hypixel.hytale.codec.KeyedCodec<>("Seconds", ScaledFloat.CODEC, true), (a, v) -> a.seconds = v, a -> a.seconds).add()
            .append(new com.hypixel.hytale.codec.KeyedCodec<>("Actions", ActionList.CODEC, true), (a, v) -> a.actions = v, a -> a.actions).add()
            .build();

    private ScaledFloat seconds = ScaledFloat.of(0.5f);
    private ActionList actions = ActionList.EMPTY;

    /** Whether this Delay has no explicit Actions — the flat-Delay transform's target. */
    public boolean isBareDelay() {
        return actions.isEmpty();
    }

    /** The flat-Delay transform (ActionList): the list remainder becomes our continuation. */
    public void absorbContinuation(ActionList continuation)
    {
        this.actions = continuation;
    }

    @Override
    public void link(LinkContext ctx)
    {
        seconds.resolve(ctx, "Seconds");
        seconds.validateRange(ctx, "Seconds", 0.0f, 3600.0f);
        actions.link(ctx, "Actions");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        actions.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        AbilityScheduler scheduler = ctx.store.getResource(AbilityScheduler.getResourceType());
        if (actions.isEmpty()) return;

        // Snapshot everything the delayed run needs; the captured program keeps the
        // compiled instruction array alive across hot reloads.
        AbilityProgram program = ctx.program;
        Ref<EntityStore> caster = ctx.caster;
        Ref<EntityStore> self = ctx.self;
        int level = ctx.level;
        int slot = ctx.slot;
        long castId = ctx.castId;
        float chargeFraction = ctx.chargeFraction;
        int chargeLevel = ctx.chargeLevel;
        boolean fromTrigger = ctx.fromTrigger;
        ActionList list = actions;

        scheduler.scheduleIn(ctx.tick(), ctx.secondsToTicks(ctx.scaled(seconds)), (store, commandBuffer, tick) ->
        {
            if (!caster.isValid()) return;

            AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
            AbilityContext delayed = pool.acquire();
            delayed.begin(store, commandBuffer, caster, program, level, castId);
            delayed.slot = slot;
            delayed.chargeFraction = chargeFraction;
            delayed.chargeLevel = chargeLevel;
            delayed.fromTrigger = fromTrigger;
            if (self != null && self.isValid()) delayed.self = self;
            try
            {
                list.run(delayed);
            }
            finally
            {
                pool.release(delayed);
            }
        });
    }
}
