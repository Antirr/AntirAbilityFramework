package me.antir.abilityframework.builtin.ability3.systems.construct;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructInteractions;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructActions;
import me.antir.abilityframework.builtin.ability3.core.action.combat.DealDamageAction;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import javax.annotation.Nonnull;

/** Runs a construct's OnHitBy hooks when it takes damage (design doc 8.5). */
public class ConstructHitSystem extends DamageEventSystem
{
    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(Construct.getComponentType(), ConstructInteractions.getComponentType());
    }

    @Override
    public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
    {
        if (damage.isCancelled() || damage.getAmount() <= 0.0f) return;
        if (Boolean.TRUE.equals(damage.getMetaObject(DealDamageAction.TRIGGER_DAMAGE))) return;

        ConstructInteractions interactions = chunk.getComponent(entityIdx, ConstructInteractions.getComponentType());
        if (interactions == null || interactions.program() == null || interactions.onHitBy().isEmpty()) return;

        Ref<EntityStore> construct = chunk.getReferenceTo(entityIdx);
        if (Suspension.isSuspended(commandBuffer, construct, Suspension.INTERACTIONS)) return;

        Ref<EntityStore> attacker = damage.getSource() instanceof Damage.EntitySource entitySource ? entitySource.getRef() : null;
        if (attacker != null && (!attacker.isValid() || AbilityContext.sameEntity(attacker, construct)))
            attacker = null;
        ConstructActions.run(store, commandBuffer, construct, interactions.program(), interactions.onHitBy(), attacker);
    }
}
