package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/** {@code target.distance}: metres from the caster to the victim. */
public final class DistanceTerm implements Term
{
    public static final DistanceTerm INSTANCE = new DistanceTerm();

    private DistanceTerm() {}

    @Override
    public Stage getStage() {
        return Stage.TARGET;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        if (entityRef == null || !entityRef.isValid()) return 0.0f;
        Ref<EntityStore> caster = context.getCasterRef();
        if (!caster.isValid()) return 0.0f;

        TransformComponent from = context.getComponent(caster, TransformComponent.getComponentType());
        TransformComponent to = context.getComponent(entityRef, TransformComponent.getComponentType());
        if (from == null || to == null) return 0.0f;

        Vector3d origin = from.getPosition();
        return (float) origin.distance(to.getPosition());
    }
}
