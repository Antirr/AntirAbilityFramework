package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * An authored {@code @Param}: one number per level. {@link Stage#LEVEL}, so a formula of only
 * constants, {@code Level} and params bakes to a table; this is reached only in mixed formulas such
 * as {@code "20 + 15 * $Charge + 4 * @Level"}.
 */
public final class ParamTerm implements Term
{
    private final float[] perLevel;

    public ParamTerm(float[] perLevel) {
        this.perLevel = perLevel != null && perLevel.length > 0 ? perLevel : new float[] { 0.0f };
    }

    @Override
    public Stage getStage() {
        return Stage.LEVEL;
    }

    /** The value at a level, clamped to the table. Also used by the compiler when baking. */
    public float at(int level)
    {
        int index = level - 1;
        if (index < 0) index = 0;
        else if (index >= this.perLevel.length) index = this.perLevel.length - 1;
        return this.perLevel[index];
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef) {
        return at(context.getLevel());
    }

    @Override
    public String toString() {
        return "param[" + this.perLevel.length + " levels]";
    }
}
