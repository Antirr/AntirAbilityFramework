package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * {@code Component.[Target.]<Name>}: 1 when the subject (caster, or the victim in scope) carries an
 * authorable component. The read half of {@code AddComponent}/{@code RemoveComponent}, over the same
 * allow-list; an unknown name fails the load. For authored marks use {@code Marker.<Id>}.
 */
public final class ComponentTerm implements Term
{
    private static final String TARGET_PREFIX = "Target.";

    public static final Binder BINDER = ComponentTerm::bind;

    private final ComponentType<EntityStore, ?> type;
    private final boolean readTarget;

    private ComponentTerm(ComponentType<EntityStore, ?> type, boolean readTarget)
    {
        this.type = type;
        this.readTarget = readTarget;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        boolean readTarget = args.startsWith(TARGET_PREFIX);
        String name = readTarget ? args.substring(TARGET_PREFIX.length()) : args;
        AbilityVocabulary.ComponentSpec<?> spec = AbilityVocabulary.component(name);
        return spec == null ? null : new ComponentTerm(spec.type(), readTarget);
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
        return context.getStore().getComponent(subject, this.type) != null ? 1.0f : 0.0f;
    }
}
