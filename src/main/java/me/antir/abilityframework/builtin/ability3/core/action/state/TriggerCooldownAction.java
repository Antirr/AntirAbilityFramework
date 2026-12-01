package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.calc.CalculatorRef;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Arms a cooldown on the caster's ability components from within Execute — the dynamic
 * counterpart to a static CooldownDef (design doc 5.1). Two modes:
 *
 * <ul>
 *   <li><b>No values</b> — {@code {"Type": "TriggerCooldown"}} arms the cooldown DEFINED on
 *       the ability (or its current state): a manual trigger for abilities that don't
 *       auto-arm (author {@code Cooldown {"Seconds": 0}} on the ability so the activation
 *       path arms nothing, and fire the real cooldown here on whatever the payload deems a
 *       successful cast).</li>
 *   <li><b>Explicit values</b> — {@code Seconds} (optionally times a {@code Calculator}) sets
 *       the period and {@code Charges} the pool size, both computed NOW. An escalating
 *       cooldown reads a fired-count var through the calculator; an ammo pool sizes
 *       {@code Charges} by level/stats: {@code {"Type": "TriggerCooldown", "Seconds": 1.0,
 *       "Calculator": {"Type": "Expression", "Expr": "2 + 18 * floor(n / 4)",
 *       "Bind": {"n": {"Var": "fireCount"}}}}}.</li>
 * </ul>
 *
 * <p>{@code Ability} targets a named learned ability; omit it to arm the running slot. This
 * drives the ability-level charge pool ({@code hasCharge}/{@code consumeCharge}); per-move
 * cooldown timers are a separate mechanism.
 */
public class TriggerCooldownAction implements Action
{
    public static final BuilderCodec<TriggerCooldownAction> CODEC = BuilderCodec.builder(TriggerCooldownAction.class, TriggerCooldownAction::new)
        .append(new KeyedCodec<>("Ability", Codec.STRING), (a, v) -> a.ability = v, a -> a.ability)
        .documentation("Learned ability id to arm; omit for the running slot.").add()
        .append(new KeyedCodec<>("Seconds", ScaledFloat.CODEC), (a, v) -> a.seconds = v, a -> a.seconds)
        .documentation("Period / per-charge refill in seconds; omit to arm the ability's defined Cooldown.").add()
        .append(new KeyedCodec<>("Calculator", CalculatorRef.CODEC), (a, v) -> a.calculator = v, a -> a.calculator)
        .documentation("Optional runtime multiplier on Seconds — read a fired-count var to escalate.").add()
        .append(new KeyedCodec<>("Charges", ScaledFloat.CODEC), (a, v) -> a.charges = v, a -> a.charges)
        .documentation("Pool size (level-scaled, rounded); defaults to the defined charges, else 1.").add()
        .append(new KeyedCodec<>("Between", ScaledFloat.CODEC), (a, v) -> a.between = v, a -> a.between)
        .documentation("Optional min gap in seconds between consecutive spends (per-charge global cooldown).").add()
        .build();

    private String ability = "";
    private ScaledFloat seconds;
    private CalculatorRef calculator;
    private ScaledFloat charges;
    private ScaledFloat between;

    @Override
    public void link(LinkContext ctx)
    {
        if (seconds != null) seconds.resolve(ctx, "Seconds");
        if (charges != null) charges.resolve(ctx, "Charges");
        if (between != null) between.resolve(ctx, "Between");
        if (calculator != null) calculator.resolve(ctx, "Calculator");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        boolean named = ability != null && !ability.isEmpty();
        // A move-dispatch cast arms THAT move's pool; a named or timeline cast arms the ability pool.
        AbilityProgram program = named
            ? AbilityDefinitions.programFor(ctx.commandBuffer, ctx.caster, ability) : ctx.program;
        if (program == null) return;
        String abilityId = named ? ability : program.id;
        int level = Math.min(AbilityBooks.level(ctx.commandBuffer, ctx.caster, abilityId), program.maxLevel);
        int moveIndex = named ? -1 : ctx.moveIndex;
        boolean onMove = moveIndex >= 0 && moveIndex < program.moves.length;

        long cooldownTicks;
        int maxCharges;
        if (seconds != null)
        {
            // Explicit dynamic values, computed against the live cast.
            float secondsValue = ctx.scaled(seconds);
            if (calculator != null) secondsValue *= calculator.compute(ctx, null);
            cooldownTicks = Math.max(0, Math.round((double) secondsValue * ctx.tps()));
            maxCharges = charges != null ? Math.max(1, Math.round(charges.get(level))) : 1;
        }
        else if (onMove)
        {
            // The running move's defined cooldown (a plain 1-charge cooldown unless Charges given).
            cooldownTicks = Math.max(0, Math.round(program.moves[moveIndex].cooldownSeconds.get(level) * ctx.tps()));
            maxCharges = charges != null ? Math.max(1, Math.round(charges.get(level))) : 1;
        }
        else
        {
            // The ability's (or its current state's) defined cooldown.
            AbilityProgram.State state = program.hasStates()
                ? program.state(AbilityBooks.state(ctx.commandBuffer, ctx.caster, abilityId, program.defaultStateName)) : null;
            ScaledFloat cd = state != null && state.cooldownSeconds != null ? state.cooldownSeconds : program.cooldownSeconds;
            int definedMax = state != null && state.maxCharges >= 0 ? AbilityProgram.chargesAt(state.maxChargesScaled, state.maxCharges, level) : AbilityProgram.chargesAt(program.maxChargesScaled, program.maxCharges, level);
            cooldownTicks = Math.max(0, Math.round(cd.get(level) * ctx.tps()));
            maxCharges = Math.max(1, charges != null ? Math.round(charges.get(level)) : definedMax);
        }

        long betweenTicks = between != null ? Math.max(0, Math.round((double) ctx.scaled(between) * ctx.tps())) : 0;
        if (onMove) AbilityBooks.triggerMoveCooldown(ctx.commandBuffer, ctx.caster, abilityId, moveIndex,
            program.moves.length, ctx.tick(), cooldownTicks, maxCharges, betweenTicks);
        else AbilityBooks.triggerCooldown(ctx.commandBuffer, ctx.caster, abilityId, ctx.tick(),
            cooldownTicks, maxCharges, ctx.tps(), betweenTicks);
    }
}
