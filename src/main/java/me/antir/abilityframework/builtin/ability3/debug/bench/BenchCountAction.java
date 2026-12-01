package me.antir.abilityframework.builtin.ability3.debug.bench;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Increments a named {@link BenchCounters} counter. The benchmark assets hang these on
 * projectile lifecycle hooks so stress runs can verify "every projectile accounted for"
 * (and compare sequential vs parallel ticking) without logging or damage side effects.
 */
public class BenchCountAction implements Action
{
    public static final BuilderCodec<BenchCountAction> CODEC = BuilderCodec.builder(BenchCountAction.class, BenchCountAction::new)
        .append(new KeyedCodec<>("Counter", Codec.STRING), (a, v) -> a.counter = v, a -> a.counter)
        .documentation("Counter name shown by /aaf bench report.")
        .add()
        .build();

    private String counter = "count";

    @Override
    public void execute(AbilityContext ctx)
    {
        BenchCounters.increment(counter);
    }
}
