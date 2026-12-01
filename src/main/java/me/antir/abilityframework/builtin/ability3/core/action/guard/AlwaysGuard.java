package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;

/** Constant guard, mostly useful for testing branches: {"Type": "Always", "Value": false} always aborts. */
public class AlwaysGuard implements Action
{
    public static final BuilderCodec<AlwaysGuard> CODEC = BuilderCodec.builder(AlwaysGuard.class, AlwaysGuard::new)
        .append(new KeyedCodec<>("Value", Codec.BOOLEAN), (c, v) -> c.value = v, c -> c.value).add()
        .build();

    private boolean value = true;

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (!value) ctx.fail(FailReason.GUARD, "Always");
    }
}
