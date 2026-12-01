package me.antir.abilityframework.builtin.radial;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.radial.component.RadialHold;

import javax.annotation.Nonnull;

/**
 * Holds somebody's input open for as long as the wheel that took the mouse is still up, and hands it
 * back half a second after that wheel closes.
 *
 * <p>The problem it exists for belongs to no one feature: opening a cursor page makes the CLIENT
 * release the mouse, so every live interaction chain reports a release on that tick and the server
 * cannot tell that apart from the player letting go. Anything opened by holding a button therefore
 * dies the instant the player opens its own menu, which is the one thing a menu must not do.
 *
 * <h2>Renewed rather than set once</h2>
 * The freeze is a short deadline pushed forward every tick the wheel is still up. A single long
 * freeze would be a promise made by a page that can then vanish — a dismissal the server never hears
 * about, a disconnect, a world change — and nothing would be left to keep it. Renewing means every
 * way this system can stop running bounds the damage to {@link RadialHold#RENEW_TICKS}.
 *
 * <h2>The grace needs no re-press detection</h2>
 * When the wheel is gone the freeze is shortened ONCE to {@link RadialHold#GRACE_TICKS} and the
 * marker comes off. Nothing then props the hold up, and whoever is really holding the button wins: a
 * player still on the key has their own hold refresh it within a tick, and a player who has let go
 * has the runner's own sweep end it when the grace lapses. Trying to observe the re-press instead
 * would mean racing the input layer for an answer it already has.
 */
public final class RadialHoldSystem extends EntityTickingSystem<EntityStore>
{
    /** Built on first ask, once the component type exists; see {@link #getQuery}. */
    private Query<EntityStore> query;

    @Nonnull
    @Override
    public Query<EntityStore> getQuery()
    {
        if (this.query == null)
        {
            // Not cached when the type is absent: getQuery can be asked before the component is
            // registered, and an empty archetype remembered from that moment would switch the system
            // off for the life of the server with nothing to show for it.
            ComponentType<EntityStore, RadialHold> type = RadialHold.getComponentType();
            if (type == null) return Archetype.empty();
            this.query = Archetype.of(type);
        }
        return this.query;
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        ComponentType<EntityStore, RadialHold> type = RadialHold.getComponentType();
        if (type == null) return;

        RadialHold hold = chunk.getComponent(entityIdx, type);
        if (hold == null) return;

        Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);
        if (ref == null || !ref.isValid()) return;

        long tick = store.getExternalData().getWorld().getTick();

        if (RadialHolds.stillOpen(store, ref, hold))
        {
            RadialHolds.freeze(commandBuffer, ref, tick + RadialHold.RENEW_TICKS);
            return;
        }

        // The wheel has gone. Shorten the promise to the grace and stop propping the hold up — one
        // write, then the marker comes off and this entity leaves the query.
        RadialHolds.freeze(commandBuffer, ref, tick + RadialHold.GRACE_TICKS);
        commandBuffer.tryRemoveComponent(ref, type);
    }
}
