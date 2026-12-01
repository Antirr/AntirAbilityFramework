package me.antir.abilityframework.builtin.ability3.core.spawn;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * The built-in cap policies: {@code Fail} (trim the request to what fits), {@code
 * ReplaceOldest} (evict the oldest group members to make room). Registered by
 * {@link SpawnStrategies#bootstrap()}.
 */
public final class CapPolicies
{
    public static final CapPolicy FAIL = (ctx, tracker, group, spawnCount, overflow) -> spawnCount - overflow;
    public static final CapPolicy REPLACE_OLDEST = new ReplaceOldest();

    private CapPolicies() {}

    static final class ReplaceOldest implements CapPolicy
    {
        @Override
        public int resolveOverflow(AbilityContext ctx, SummonTracker tracker, String group, int spawnCount, int overflow)
        {
            for (int i = 0; i < overflow; i++)
            {
                Ref<EntityStore> oldest = tracker.oldestInGroup(ctx.store, group);
                if (oldest == null) break;
                UUIDComponent uuid = ctx.commandBuffer.getComponent(oldest, UUIDComponent.getComponentType());
                if (uuid != null) tracker.remove(uuid.getUuid());
                ctx.commandBuffer.removeEntity(oldest, RemoveReason.REMOVE);
            }
            return spawnCount;
        }
    }
}
