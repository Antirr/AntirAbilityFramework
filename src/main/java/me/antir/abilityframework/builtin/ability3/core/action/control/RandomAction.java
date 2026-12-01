package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Runs exactly ONE of its {@code Choices}, picked weight-proportionally with the cast RNG —
 * the data-driven roulette behind random reward/effect tables. Weights are ScaledFloats
 * (level-scaled/@Param-capable), re-read per execution, so a table can drift with ability
 * level; a choice whose weight resolves ≤ 0 is never picked (a cheap way to level-gate an
 * entry). The branch runs in the SAME cast context (targets, AbilityData, result), so a
 * failing branch fails the surrounding list like any inline action.
 *
 * <pre>{"Type": "Random", "Choices": [
 *   {"Weight": 3, "Actions": [{"Type": "ModifyStat", "Stat": "Health", "Amount": 50}]},
 *   {"Weight": 1, "Actions": [{"Type": "SetFlag", "Flag": "TranscendentFlow"}]}
 * ]}</pre>
 */
public class RandomAction implements Action
{
    /** One weighted branch of the table. */
    public static class Choice
    {
        public static final BuilderCodec<Choice> CODEC = BuilderCodec.builder(Choice.class, Choice::new)
            .append(new KeyedCodec<>("Weight", ScaledFloat.CODEC), (c, v) -> c.weight = v, c -> c.weight)
            .documentation("Relative pick weight (default 1). ≤ 0 removes the choice from the roll.").add()
            .append(new KeyedCodec<>("Actions", ActionList.CODEC), (c, v) -> c.actions = v != null ? v : ActionList.EMPTY, c -> c.actions)
            .documentation("The branch run when this choice is picked.").add()
            .build();

        private ScaledFloat weight = ScaledFloat.of(1.0f);
        private ActionList actions = ActionList.EMPTY;
    }

    public static final BuilderCodec<RandomAction> CODEC = BuilderCodec.builder(RandomAction.class, RandomAction::new)
        .append(new KeyedCodec<>("Choices", new ArrayCodec<>(Choice.CODEC, Choice[]::new)), (a, v) -> a.choices = v != null ? v : new Choice[0], a -> a.choices)
        .documentation("Weighted branches; exactly one is picked and run per execution.").add()
        .build();

    private Choice[] choices = new Choice[0];

    @Override
    public void link(LinkContext ctx)
    {
        if (choices.length == 0)
        {
            ctx.error("Random needs at least one entry in \"Choices\"");
            return;
        }
        ctx.push("Choices");
        for (int i = 0; i < choices.length; i++)
        {
            ctx.push("[" + i + "]");
            choices[i].weight.resolve(ctx, "Weight");
            choices[i].actions.link(ctx, "Actions");
            ctx.pop();
        }
        ctx.pop();
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        for (Choice choice : choices)
            choice.actions.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        double total = 0.0;
        for (Choice choice : choices)
            total += Math.max(0.0f, choice.weight.value(ctx));
        if (total <= 0.0) return;

        double roll = ctx.rng.nextFloat() * total;
        Choice last = null;
        for (Choice choice : choices)
        {
            float weight = Math.max(0.0f, choice.weight.value(ctx));
            if (weight <= 0.0f) continue;
            last = choice;
            roll -= weight;
            if (roll < 0.0) break;
        }
        // Float-sum edge lands on the final weighted choice.
        if (last != null) last.actions.run(ctx);
    }
}
