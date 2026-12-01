package me.antir.abilityframework.builtin.ability3.data.calc;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * The cast's charge fraction (clamp(heldSeconds / Charge.MaxSeconds); 1 when the ability
 * has no Charge phase). {@code {"Type": "Charge"}} inside a Product composes charge
 * scaling into any calculator chain.
 */
public class ChargeCalculator implements Calculator
{
    public static final BuilderCodec<ChargeCalculator> CODEC = BuilderCodec.builder(ChargeCalculator.class, ChargeCalculator::new).build();

    @Override
    public float compute(AbilityContext ctx, Ref<EntityStore> target) {
        return ctx.chargeFraction;
    }
}
