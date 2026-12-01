package me.antir.abilityframework.builtin.stance;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * Whether a press that reached {@code SetStance} is a real press.
 *
 * <p>A key already held when its binding changes fires the NEW binding by itself, and a stance key
 * is the worst place in the game for that: the phantom press silently re-points every other key the
 * owner has. A host that runs an input latch — one that remembers which root each held key was
 * bound to when it went down — can recognise that echo, and installs the answer here.
 *
 * <p>Open by default, because the echo is a consequence of REBINDING keys under a held finger, and
 * a host doing nothing of the sort has no echo to suppress. Refusing presses on a server with no
 * latch would refuse all of them, since there would be no observation for any key to match.
 *
 * @see StanceModule#setPressGate
 */
@FunctionalInterface
public interface StancePressGate
{
    /** The gate nobody installed: every press is genuine. */
    StancePressGate OPEN = (context, commandBuffer, entity, type) -> false;

    /** Whether this press should be refused as an echo of a binding that changed under a held key. */
    boolean blocked(@Nullable InteractionContext context, CommandBuffer<EntityStore> commandBuffer,
                    @Nullable Ref<EntityStore> entity, InteractionType type);
}
