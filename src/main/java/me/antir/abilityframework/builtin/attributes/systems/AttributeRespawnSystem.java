package me.antir.abilityframework.builtin.attributes.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.RespawnSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * On respawn (DeathComponent removed), restores every attribute's current value to its
 * full formula result — equivalent to full health/mana after death.
 *
 * <p>This system runs alongside Hytale's built-in {@code ClearEntityEffectsRespawnSystem},
 * which removes active effects. The temporary modifier layer is already gone by now —
 * {@link AttributeDeathSystem} dropped it at death — so the formula here reflects only
 * {@link AttributeModifier.PersistenceType#KEEP}
 * grants: equipment, titles, traits, archetypes, and output-derived modifiers.
 *
 * <p>Also replays every attribute's OUTPUTS from its post-respawn value. Outputs fire only when the
 * source changes, so a derived attribute would otherwise hold whatever it was left with at death
 * until the source next moves; the reseed puts it back in step with the restored value.
 *
 * <p>Registered by {@code AttributesModule} — every content plugin gets it.
 */
public class AttributeRespawnSystem extends RespawnSystems.OnRespawnSystem
{
    private static final Query<EntityStore> QUERY = Archetype.of(EntityAttributeMap.getComponentType());

    @Nullable
    @Override
    public Query<EntityStore> getQuery()
    {
        return QUERY;
    }

    @Override
    public void onComponentRemoved(@Nonnull Ref<EntityStore> ref,
                                    @Nonnull DeathComponent component,
                                    @Nonnull Store<EntityStore> store,
                                    @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        EntityAttributeMap map = commandBuffer.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;

        EntityAttributeValue[] values = map.getValues();
        for (int i = 0; i < values.length; i++)
        {
            if (values[i] != null) map.recalculateToFull(i);
        }
        AttributeService.reseedOutputs(ref, store);
    }
}
