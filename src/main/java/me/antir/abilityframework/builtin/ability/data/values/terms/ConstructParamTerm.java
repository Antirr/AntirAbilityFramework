package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * A construct param ({@code @Radius} inside a construct file), read by slot from the params the
 * spawning ability stamped on the entity. {@link Stage#CAST}: params never change after spawn.
 */
public final class ConstructParamTerm implements Term
{
    private final int slot;

    /** Read when the entity running the behaviour is not a construct. */
    private final float fallback;

    public ConstructParamTerm(int slot, float fallback)
    {
        this.slot = slot;
        this.fallback = fallback;
    }

    @Override
    public Stage getStage() {
        return Stage.CAST;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        // A block being stamped wins: the spawner resolves the construct's Lifetime and Pulse from
        // these params before the entity exists.
        float[] stamping = context.stamped;
        if (stamping != null) return this.slot < stamping.length ? stamping[this.slot] : this.fallback;

        // Always the behaviour's subject, never its target.
        ConstructEntity construct = context.getStore()
            .getComponent(context.getCasterRef(), ConstructEntity.getComponentType());
        return construct != null ? construct.param(this.slot, this.fallback) : this.fallback;
    }

    @Override
    public String toString() {
        return "constructParam[" + this.slot + "]";
    }
}
