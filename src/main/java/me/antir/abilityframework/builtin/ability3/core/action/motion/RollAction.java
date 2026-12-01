package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.DataScope;
import me.antir.abilityframework.builtin.ability3.core.action.state.CaptureValueAction;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Rolls a uniform random number in {@code [Min, Max]} with the cast RNG and writes it to an
 * {@link AbilityData} number — the randomness companion to {@link CaptureValueAction} (which
 * writes deterministic values). Because the roll lands on the blackboard, later actions read
 * it back (data calculators, FetchValue) and a wind-down list can revert EXACTLY what a random
 * buff applied instead of guessing at the range.
 *
 * <pre>{"Type": "Roll", "Key": "ZoneSurge", "Min": 3, "Max": 5, "Scope": "Caster"}</pre>
 */
public class RollAction implements Action
{
    public static final BuilderCodec<RollAction> CODEC = BuilderCodec.builder(RollAction.class, RollAction::new)
        .append(new KeyedCodec<>("Key", Codec.STRING, true), (a, v) -> a.key = v, a -> a.key).add()
        .append(new KeyedCodec<>("Min", ScaledFloat.CODEC), (a, v) -> a.min = v, a -> a.min)
        .documentation("Lower bound of the roll (inclusive; default 0).").add()
        .append(new KeyedCodec<>("Max", ScaledFloat.CODEC), (a, v) -> a.max = v, a -> a.max)
        .documentation("Upper bound of the roll (default 1).").add()
        .append(new KeyedCodec<>("Scope", DataScope.CODEC), (a, v) -> a.scope = v != null ? v : DataScope.Auto, a -> a.scope).add()
        .build();

    private String key = "";
    private transient int keyIndex;
    private ScaledFloat min = ScaledFloat.of(0.0f);
    private ScaledFloat max = ScaledFloat.of(1.0f);
    private DataScope scope = DataScope.Auto;

    @Override
    public void link(LinkContext ctx)
    {
        if (key.isEmpty()) ctx.error("Roll is missing its \"Key\"");
        else keyIndex = DataKeys.intern(key);
        min.resolve(ctx, "Min");
        max.resolve(ctx, "Max");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        double lo = ctx.scaled(min);
        double hi = ctx.scaled(max);
        if (hi < lo) { double swap = lo; lo = hi; hi = swap; }
        double rolled = lo + ctx.rng.nextFloat() * (hi - lo);
        switch (scope)
        {
            case Self -> write(ctx, ctx.self, rolled);
            case Caster -> write(ctx, ctx.caster, rolled);
            case Targets -> { for (int i = 0; i < ctx.targetCount; i++) write(ctx, ctx.targets[i], rolled); }
            case Auto ->
            {
                if (ctx.targetCount == 0) write(ctx, ctx.self, rolled);
                else for (int i = 0; i < ctx.targetCount; i++) write(ctx, ctx.targets[i], rolled);
            }
        }
    }

    private void write(AbilityContext ctx, Ref<EntityStore> target, double rolled)
    {
        if (target == null || !target.isValid()) return;
        ctx.ensureComponent(target, AbilityData.getComponentType()).setNumber(keyIndex, rolled);
    }
}
