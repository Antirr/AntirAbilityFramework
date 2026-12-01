package me.antir.abilityframework.builtin.ability.data.values;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;

import javax.annotation.Nullable;

/**
 * One runtime input a {@link Value} can read (a caster stat, the charge tier, a target's missing
 * health, an ability pool).
 *
 * <ul>
 * <li>A shared stateless flyweight: anything mutable belongs on the context.</li>
 * <li>The stage lives on the bound instance, not the registration: {@code Stat.Strength} settles at
 *     {@link Stage#CAST}, {@code Stat.Target.Strength} at {@link Stage#TARGET}.</li>
 * </ul>
 */
public interface Term
{
    Term[] EMPTY_ARRAY = new Term[0];

    /** When a value reading this term can first be resolved. */
    Stage getStage();

    /**
     * @param entityRef the per-victim subject, or null with no victim in scope. A {@link Stage#TARGET}
     *                  term must fall back to the caster when this is null or invalid.
     */
    float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef);

    /** The per-victim subject when {@code readTarget} and it is live, else the caster. */
    static Ref<EntityStore> subject(AbilityContext context, boolean readTarget, @Nullable Ref<EntityStore> entityRef) {
        return readTarget && entityRef != null && entityRef.isValid() ? entityRef : context.getCasterRef();
    }

    /** The read half alone, so a stateless fixed term can be a lambda (see {@link #of}). */
    @FunctionalInterface
    interface Fn
    {
        float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef);
    }

    static Term of(Stage stage, Fn fn)
    {
        return new Term()
        {
            @Override
            public Stage getStage() {
                return stage;
            }

            @Override
            public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef) {
                return fn.value(context, entityRef);
            }
        };
    }

    /**
     * Binds an authored argument ({@code Stat.Strength}) to a flyweight term once at link, so one
     * registered name covers a family whose members come from assets.
     */
    interface Binder
    {
        /**
         * @param args everything after the first {@code '.'}, e.g. {@code "Target.Strength"} for
         *             {@code "Stat"}
         * @return null when the argument names nothing real (becomes a link error)
         */
        @Nullable
        Term bind(String args);
    }
}
