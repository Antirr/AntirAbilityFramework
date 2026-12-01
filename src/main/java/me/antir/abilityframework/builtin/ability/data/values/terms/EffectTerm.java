package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.effect.ApplyEffect;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * {@code Effect.[Target.]<Id>}: 1 while the subject (caster, or the victim in scope) has that entity
 * effect active. The predicate form of {@code HasEffect}; the id resolves at load.
 */
public final class EffectTerm implements Term
{
    private static final String TARGET_PREFIX = "Target.";

    public static final Binder BINDER = EffectTerm::bind;

    private final int effectIndex;
    private final boolean readTarget;

    private EffectTerm(int effectIndex, boolean readTarget)
    {
        this.effectIndex = effectIndex;
        this.readTarget = readTarget;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        boolean readTarget = args.startsWith(TARGET_PREFIX);
        String name = readTarget ? args.substring(TARGET_PREFIX.length()) : args;
        int index = ApplyEffect.indexOf(name);
        return index == Integer.MIN_VALUE ? null : new EffectTerm(index, readTarget);
    }

    @Override
    public Stage getStage() {
        return this.readTarget ? Stage.TARGET : Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        Ref<EntityStore> subject = Term.subject(context, this.readTarget, entityRef);
        if (subject == null || !subject.isValid()) return 0.0f;

        EffectControllerComponent controller =
            context.getStore().getComponent(subject, EffectControllerComponent.getComponentType());
        if (controller == null) return 0.0f;
        for (int index : controller.getActiveEffectIndexes())
        {
            if (index == this.effectIndex) return 1.0f;
        }
        return 0.0f;
    }
}
