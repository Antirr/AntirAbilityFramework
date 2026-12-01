package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.event.events.ecs.BreakBlockEvent;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.world.BlockClaims;
import org.joml.Vector3i;

import javax.annotation.Nonnull;

/**
 * The native half of {@link BlockClaims}: a claimed position cannot be mined. Framework verbs check
 * {@code Blocks.breakable}; the engine does not, so this cancels {@code BreakBlockEvent}, which fires for
 * every entity-driven break.
 *
 * <p>Breaks with no breaker (explosions, fire) fire {@code EnvironmentBreakBlockEvent}, which cannot be
 * cancelled; blast-proof positions need a block type with no {@code Gathering}, which is why barrier
 * blocks are authored like bedrock.
 */
public final class ClaimSystems
{
    private ClaimSystems() {}

    /** Refuses a hand-mined break on a position something still holds. */
    public static final class Break extends EntityEventSystem<EntityStore, BreakBlockEvent>
    {
        public Break() {
            super(BreakBlockEvent.class);
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                           @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer,
                           @Nonnull BreakBlockEvent event)
        {
            if (event.isCancelled()) return;

            // BlockClaims' fast path is one volatile read when nothing is claimed; this runs on every break.
            Vector3i at = event.getTargetBlock();
            World world = store.getExternalData().getWorld();
            if (BlockClaims.claimed(world, at.x, at.y, at.z)) event.setCancelled(true);
        }

        /** Every breaker, not only players: the claim is about the block. */
        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }
    }
}
