package me.antir.abilityframework.builtin.ability3.systems.combat;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.protocol.CombatTextUpdate;
import com.hypixel.hytale.server.core.modules.entity.EntityModule;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entity.tracker.EntityTrackerSystems;
import com.hypixel.hytale.server.core.modules.entityui.EntityUIModule;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.PlayerUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Floating combat text for NON-player attackers: the engine's own damage-UI system only
 * queues a {@link CombatTextUpdate} when the damage source entity is a player (numbers
 * are "your hits" feedback), so NPC casts — cards, techniques, anything through the
 * ability pipeline or native attacks — show nothing. This fills the gap: when the source
 * is an entity but not a player, every player who can currently see the victim gets the
 * same combat text the engine would have sent.
 */
public final class NpcCombatTextSystem extends DamageEventSystem
{
    private final Query<EntityStore> query = Query.and(
        EntityModule.get().getVisibleComponentType(),
        EntityUIModule.get().getUIComponentListType());

    @Nullable
    @Override
    public SystemGroup<EntityStore> getGroup() {
        return DamageModule.get().getInspectDamageGroup();
    }

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return query;
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                       @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                       @Nonnull Damage damage)
    {
        if (damage.getAmount() <= 0.0f) return;
        if (!(damage.getSource() instanceof Damage.EntitySource entitySource)) return;
        Ref<EntityStore> source = entitySource.getRef();
        // Player attackers are the engine system's job — don't double-send.
        if (!source.isValid() || commandBuffer.getComponent(source, PlayerRef.getComponentType()) != null) return;

        Ref<EntityStore> victim = archetypeChunk.getReferenceTo(index);
        Float hitAngleDeg = damage.getIfPresentMetaObject(Damage.HIT_ANGLE);
        CombatTextUpdate update = new CombatTextUpdate(
            hitAngleDeg == null ? 0.0f : hitAngleDeg,
            Integer.toString((int) Math.floor(damage.getAmount())),
            // The 03-09-2026 build added a tint. Null keeps the client's own colour for the number,
            // which is what this system got before the parameter existed.
            null);
        PlayerUtil.forEachPlayerThatCanSeeEntity(victim, (playerEntity, playerRef, accessor) ->
        {
            EntityTrackerSystems.EntityViewer viewer =
                accessor.getComponent(playerEntity, EntityTrackerSystems.EntityViewer.getComponentType());
            if (viewer != null) viewer.queueUpdate(victim, update);
        }, commandBuffer);
    }
}
