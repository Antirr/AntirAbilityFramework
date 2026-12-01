package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Runs the child actions Count times: {@code {"Type": "Repeat", "Count": "@Count",
 * "IntervalSeconds": 0.3, "Actions": [...]}}. Count is a {@link ScaledFloat}, so a
 * talent/modifier can turn one swing into two without new structure — the split-payload
 * primitive for non-construct abilities (constructs get the same from SpawnConstruct Count).
 *
 * <p>Beat 1 runs inline with the live context (targets intact). With IntervalSeconds > 0
 * later beats run on the timing wheel with an EMPTY target buffer — queries re-gather,
 * same stance as Delay (a 0.3s-old target snapshot is a stale aim). With no interval the
 * beats all run inline back to back.
 */
public class RepeatAction implements Action
{
    public static final BuilderCodec<RepeatAction> CODEC;

    private ScaledFloat count = ScaledFloat.of(1.0f);
    private ScaledFloat intervalSeconds = ScaledFloat.of(0.0f);
    private ActionList actions = ActionList.EMPTY;

    @Override
    public void link(LinkContext ctx)
    {
        count.resolve(ctx, "Count");
        count.validateRange(ctx, "Count", 1.0f, 32.0f);
        intervalSeconds.resolve(ctx, "IntervalSeconds");
        intervalSeconds.validateRange(ctx, "IntervalSeconds", 0.0f, 60.0f);
        actions.link(ctx, "Actions");
        if (actions.isEmpty()) ctx.error("Repeat has no \"Actions\" to run");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        actions.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        int beats = Math.max(1, Math.round(ctx.scaled(count)));
        int intervalTicks = ctx.secondsToTicks(ctx.scaled(intervalSeconds));

        actions.run(ctx);
        if (beats == 1) return;

        if (intervalTicks <= 0)
        {
            for (int i = 1; i < beats; i++)
                actions.run(ctx);
            return;
        }

        // Snapshot everything the delayed beats need (DelayAction's shape); the captured
        // program keeps the compiled instruction array alive across hot reloads.
        AbilityScheduler scheduler = ctx.store.getResource(AbilityScheduler.getResourceType());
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
        for (int i = 1; i < beats; i++)
        {
            scheduler.scheduleIn(ctx.tick(), i * intervalTicks, (store, commandBuffer, tick) ->
            {
                if (!caster.isValid()) return;
                AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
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
                    list.run(beat);
                }
                finally
                {
                    pool.release(beat);
                }
            });
        }
    }

    static
    {
        CODEC = BuilderCodec.builder(RepeatAction.class, RepeatAction::new)
                .append(new KeyedCodec<>("Count", ScaledFloat.CODEC), (a, v) -> a.count = v, a -> a.count)
                .documentation("How many times the Actions run (1-32); @Param/expression friendly.").add()
                .append(new KeyedCodec<>("IntervalSeconds", ScaledFloat.CODEC), (a, v) -> a.intervalSeconds = v, a -> a.intervalSeconds)
                .documentation("Seconds between beats; 0 = all inline this pulse. Delayed beats re-gather targets.").add()
                .append(new KeyedCodec<>("Actions", ActionList.CODEC, true), (a, v) -> a.actions = v, a -> a.actions).add()
                .build();
    }
}
