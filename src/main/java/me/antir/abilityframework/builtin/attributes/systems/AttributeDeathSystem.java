package me.antir.abilityframework.builtin.attributes.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * On death (DeathComponent added), drops every
 * {@link AttributeModifier.PersistenceType#CLEAR} modifier from the entity's attribute map —
 * the temporary layer: buffs, stances, overcharges, effect-driven modifiers.
 *
 * <p>{@link AttributeModifier.PersistenceType#KEEP} modifiers are left in place. Those are grants
 * that outlive a death — traits, titles, archetypes/grades, equipment, and the derived modifiers
 * attribute outputs install — and nothing dispatches them again on respawn, so clearing them would
 * silently strip the entity. Persistence is declared at the modifier, by its source, which is why
 * this system needs to know nothing about any of them and no content plugin needs a re-apply pass.
 *
 * <p>Content plugins should not run their own blanket clear on death. {@code clearAllModifiers} is
 * indiscriminate and reserved for a genuine full reset (character wipe, debug); a source whose
 * modifier should survive death declares {@link AttributeModifier.PersistenceType#KEEP} instead.
 *
 * <p>Pairs with {@link AttributeRespawnSystem}, which restores values to the full formula on the way
 * back up. Registered by {@code AttributesModule} — every content plugin gets it.
 */
public class AttributeDeathSystem extends DeathSystems.OnDeathSystem
{
    private static final Query<EntityStore> QUERY = Archetype.of(EntityAttributeMap.getComponentType());

    @Nullable
    @Override
    public Query<EntityStore> getQuery()
    {
        return QUERY;
    }

    @Override
    public void onComponentAdded(@Nonnull Ref<EntityStore> ref,
                                 @Nonnull DeathComponent component,
                                 @Nonnull Store<EntityStore> store,
                                 @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        AttributeService.clearModifiers(ref, commandBuffer, AttributeModifier.PersistenceType.CLEAR);
    }
}
