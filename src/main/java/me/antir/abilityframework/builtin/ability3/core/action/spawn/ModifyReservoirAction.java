package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Reservoir;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.calc.CalculatorRef;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;
import me.antir.abilityframework.builtin.ability3.core.WheelTask;

/**
 * Feeds, drains, or sets the Reservoir of its subjects — the "feed the watcher" verb
 * (design doc 8.5).
 *
 * <ul>
 *   <li><b>Op Add</b> (default) adds {@code Amount} (negative drains). {@code RateScale}
 *       (when present) instead sets the depletion-rate multiplier: 0.05 = freeze's
 *       trickle, 1.0 = normal, 0 = frozen.</li>
 *   <li><b>Op Set</b> sets the reservoir from runtime state — Pull Orb's life is "what
 *       the cast cost, through the caster's stats at activation":
 *       {@code {"Op": "Set", "Amount": "40 + 20 * level", "Calculator": "ArcaneEfficiency"}}.
 *       Meant inside SpawnConstruct.OnSpawn where the fresh constructs are the target
 *       buffer; the value is computed NOW and applied on the next wheel tick, after the
 *       buffer flush makes those refs real.</li>
 * </ul>
 *
 * <p>{@code Target} chooses Self (the construct running the list) or Targets (the gathered
 * buffer). {@code Calculator} (optional) multiplies Amount with runtime scaling.
 */
public class ModifyReservoirAction implements Action
{
    public enum Target
    {
        Self,
        Targets;

        public static final EnumCodec<Target> CODEC = new EnumCodec<>(Target.class);
    }

    public enum Op
    {
        Add,
        Set;

        public static final EnumCodec<Op> CODEC = new EnumCodec<>(Op.class);
    }

    public static final BuilderCodec<ModifyReservoirAction> CODEC = BuilderCodec.builder(ModifyReservoirAction.class, ModifyReservoirAction::new)
        .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC), (a, v) -> a.amount = v, a -> a.amount).add()
        .append(new KeyedCodec<>("Op", Op.CODEC), (a, v) -> a.op = v, a -> a.op)
        .documentation("Add (default) feeds/drains by Amount; Set replaces the value.").add()
        .append(new KeyedCodec<>("Target", Target.CODEC), (a, v) -> a.target = v, a -> a.target)
        .documentation("Targets (default) the gathered buffer, or Self the running construct.").add()
        .append(new KeyedCodec<>("Calculator", CalculatorRef.CODEC), (a, v) -> a.calculator = v, a -> a.calculator)
        .documentation("Runtime multiplier on Amount.").add()
        .append(new KeyedCodec<>("RateScale", ScaledFloat.CODEC), (a, v) -> a.rateScale = v, a -> a.rateScale)
        .documentation("Add only: sets the reservoir's rate multiplier (1 = normal, 0.05 = trickle, 0 = frozen).").add()
        .build();

    private ScaledFloat amount = ScaledFloat.of(0.0f);
    private Op op = Op.Add;
    private Target target = Target.Targets;
    private CalculatorRef calculator;
    private ScaledFloat rateScale;

    public ModifyReservoirAction() {}

    public ModifyReservoirAction(ScaledFloat amount)
    {
        this.amount = amount;
    }

    @Override
    public void link(LinkContext ctx)
    {
        amount.resolve(ctx, "Amount");
        if (rateScale != null) rateScale.resolve(ctx, "RateScale");
        if (calculator != null) calculator.resolve(ctx, "Calculator");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        float value = ctx.scaled(amount);
        if (calculator != null) value *= calculator.compute(ctx, null);
        long tick = ctx.tick();
        int tps = ctx.tps();

        if (target == Target.Self)
        {
            apply(ctx, ctx.self, value, tick, tps);
            return;
        }
        for (int i = 0; i < ctx.targetCount; i++)
            apply(ctx, ctx.targets[i], value, tick, tps);
    }

    private void apply(AbilityContext ctx, Ref<EntityStore> ref, float value, long tick, int tps)
    {
        if (ref == null) return;
        if (op == Op.Set)
        {
            setReservoir(ctx, ref, value, tick);
            return;
        }
        if (!ref.isValid()) return;
        Reservoir reservoir = ctx.commandBuffer.getComponent(ref, Reservoir.getComponentType());
        if (reservoir == null) return;
        if (value != 0.0f) reservoir.add(value, tick, tps);
        if (rateScale != null) reservoir.setRateScale(rateScale.value(ctx), tick, tps);
    }

    /**
     * Set path: spawns go through the command buffer, so inside OnSpawn the new refs are
     * not yet materialized. Apply now if valid, else defer one wheel tick past the flush.
     */
    private void setReservoir(AbilityContext ctx, Ref<EntityStore> ref, float value, long tick)
    {
        if (ref.isValid())
        {
            Reservoir reservoir = ctx.commandBuffer.getComponent(ref, Reservoir.getComponentType());
            if (reservoir != null) reservoir.set(value, tick);
            return;
        }
        AbilityScheduler scheduler = ctx.store.getResource(AbilityScheduler.getResourceType());
        float pendingValue = value;
        scheduler.scheduleIn(tick, 1, new WheelTask()
        {
            @Override
            public void run(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, long now)
            {
                if (!ref.isValid()) return; // spawn was rolled back/removed before the flush landed
                Reservoir reservoir = commandBuffer.getComponent(ref, Reservoir.getComponentType());
                if (reservoir != null) reservoir.set(pendingValue, now);
            }
        });
    }
}
