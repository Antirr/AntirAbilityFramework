package me.antir.abilityframework.builtin.stance.interaction;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * The four lines an interaction in this module needs before it can do anything: who is using it, on
 * what buffer, at what tick, and how to refuse.
 *
 * <p>Statics rather than a base class because the interaction extends the engine type whose
 * behaviour it wants and builds its codec against that type's codec — an intermediate class would
 * have to be abstract, need its own abstract codec, and buy nothing these four methods do not.
 */
final class StanceInteractions
{
    private StanceInteractions() {}

    /** The using entity, or null when the interaction has no valid one — always a Failed state. */
    @Nullable
    static Ref<EntityStore> user(InteractionContext context)
    {
        Ref<EntityStore> entity = context.getEntity();
        if (entity == null || !entity.isValid()) return null;
        return context.getCommandBuffer() != null ? entity : null;
    }

    /**
     * The tick that scopes {@code PendingAttach}'s dedup map, taken off the buffer's own store —
     * an interaction can fire on any world and must not stamp its attach with another's clock.
     */
    static long tick(CommandBuffer<EntityStore> commandBuffer) {
        return commandBuffer.getStore().getExternalData().getWorld().getTick();
    }

    /**
     * Marks the interaction failed, which is what lets an authored {@code "Failed"} branch react —
     * play a rejection sound, keep the item rather than consuming it.
     */
    static void fail(InteractionContext context) {
        context.getState().state = InteractionState.Failed;
    }

    /** Tells the user, when they are a player. A non-player user is silently fine. */
    static void tell(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String message)
    {
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw(message));
    }
}
