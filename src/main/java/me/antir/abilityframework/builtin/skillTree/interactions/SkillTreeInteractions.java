package me.antir.abilityframework.builtin.skillTree.interactions;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * The three lines every skill-tree interaction needs before it can do anything: who is using it, how
 * to refuse, and how to say why.
 *
 * <p>Statics rather than a base class, for the reason the ability library's own
 * {@code AbilityInteractions} gives: each interaction extends the engine type whose behaviour it
 * wants and builds its codec against that type's codec, so an intermediate class would have to be
 * abstract, would need an abstract codec of its own, and would buy nothing these methods do not.
 *
 * <p>Deliberately a COPY of those three lines rather than a call into them. This module declares no
 * dependency on the gen-4 ability plugin — a server running skill trees over some other progression
 * layer is a supported shape — and three methods is a cheaper price than an import that would make
 * the whole tree package fail to load without it.
 */
public final class SkillTreeInteractions
{
    private SkillTreeInteractions() {}

    /** The using entity, or null when the interaction has no valid one — always a Failed state. */
    @Nullable
    public static Ref<EntityStore> user(InteractionContext context)
    {
        Ref<EntityStore> entity = context.getEntity();
        if (entity == null || !entity.isValid()) return null;
        return context.getCommandBuffer() != null ? entity : null;
    }

    /**
     * Marks the interaction failed, which is what lets an authored {@code "Failed"} branch react —
     * keep the item rather than consuming it, play a rejection sound.
     */
    public static void fail(InteractionContext context) {
        context.getState().state = InteractionState.Failed;
    }

    /** Tells the user, when they are a player. A non-player user is silently fine. */
    public static void tell(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String message)
    {
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw(message));
    }
}
