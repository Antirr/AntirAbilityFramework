package me.antir.abilityframework.builtin.ability.interactions;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.MovementDirection;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.input.InputState;
import me.antir.abilityframework.builtin.ability.data.cast.Modifiers;
import me.antir.abilityframework.builtin.ability.data.cast.MoveStates;

import javax.annotation.Nullable;

/**
 * Shared helpers for the ability interactions: the user, the tick, failing, telling, and the charging
 * keys' cancel, direction and layer reads.
 * Statics rather than a base class because each interaction extends a different engine type and codec.
 */
public final class AbilityInteractions
{
    private AbilityInteractions() {}

    /** The using entity, or null when there is no valid one (the caller then fails). */
    @Nullable
    public static Ref<EntityStore> user(InteractionContext context)
    {
        Ref<EntityStore> entity = context.getEntity();
        if (entity == null || !entity.isValid()) return null;
        return context.getCommandBuffer() != null ? entity : null;
    }

    /** The buffer's own world tick, so an attach is never stamped with another world's clock. */
    public static long tick(CommandBuffer<EntityStore> commandBuffer) {
        return commandBuffer.getStore().getExternalData().getWorld().getTick();
    }

    /** The buffer's world tick rate, at least 1. */
    public static int tps(CommandBuffer<EntityStore> commandBuffer) {
        return Math.max(1, commandBuffer.getStore().getExternalData().getWorld().getTps());
    }

    /** Marks the interaction failed so an authored {@code "Failed"} branch can react. */
    public static void fail(InteractionContext context) {
        context.getState().state = InteractionState.Failed;
    }

    /** Messages the user when they are a player; no-op otherwise. */
    public static void tell(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String message)
    {
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw(message));
    }

    // ======================== CHARGING KEYS ========================
    /** The client's cancel sentinel: a release that followed some other click, not a real press. */
    private static final float CHARGE_CANCELLED = -2.0f;

    /** Whether the client reported this charge as cancelled rather than released. */
    public static boolean cancelled(InteractionContext context) {
        return context.getClientState().chargeValue == CHARGE_CANCELLED;
    }

    /** Which way this press was going: the client's answer when there is one, else motion. */
    public static MovementDirection direction(InteractionContext context, CommandBuffer<EntityStore> commandBuffer,
                                              Ref<EntityStore> entity)
    {
        MovementDirection reported = context.getClientState().movementDirection;
        if (reported != null && reported != MovementDirection.None) return reported;
        return MoveStates.derive(commandBuffer.getStore(), entity);
    }

    /**
     * Whether an interaction-authored layer modifier is down now. Read live ({@code modifierNow}): a layer
     * never enters the chord table. {@link Modifiers#NONE} is never held.
     */
    public static boolean layerHeld(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, int modifier) {
        return modifier != Modifiers.NONE && InputState.modifierNow(commandBuffer, entity, tick(commandBuffer)) == modifier;
    }
}
