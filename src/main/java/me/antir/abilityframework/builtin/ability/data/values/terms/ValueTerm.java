package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import me.antir.abilityframework.builtin.ability.data.values.Value;

import javax.annotation.Nullable;

/**
 * A whole {@link Value} as a term: what a bundle param binds to when the caller passed a live
 * expression ({@code { "#Cursed_Damage": { "BaseDamage": "26 + 4 * $Charge" } }}). Compiled once in
 * the caller's scope; its stage is the wrapped value's. Level-settled params become a
 * {@link ParamTerm} instead.
 */
public final class ValueTerm implements Term
{
    private final Value value;

    public ValueTerm(Value value) {
        this.value = value;
    }

    @Override
    public Stage getStage() {
        return this.value.stage;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        // resolveNow, not get: the value may hold a scratch slot from the caller's program, which
        // this program's scratch was not sized for.
        return this.value.resolveNow(context, entityRef);
    }

    @Override
    public String toString() {
        return "value[" + this.value + "]";
    }
}
