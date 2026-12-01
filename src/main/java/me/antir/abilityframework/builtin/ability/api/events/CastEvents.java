package me.antir.abilityframework.builtin.ability.api.events;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.system.EcsEvent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;

import javax.annotation.Nullable;

/**
 * Raises the framework's observational events, skipping the two cases where one must not be raised:
 *
 * <ul>
 * <li>A probe raises nothing (it must commit nothing).</li>
 * <li>An accessor that is not a {@code CommandBuffer} (a cast run from a plain {@code Store}, e.g. a
 *     command) cannot dispatch, so the event is silently dropped.</li>
 * </ul>
 */
public final class CastEvents
{
    private CastEvents() {}

    public static void fire(AbilityContext ctx, EcsEvent event)
    {
        if (ctx == null || ctx.probing) return;
        fire(ctx.getStore(), ctx.getCasterRef(), event);
    }

    public static void fire(@Nullable ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, EcsEvent event)
    {
        if (event == null || ref == null || !ref.isValid()) return;
        if (access instanceof CommandBuffer<EntityStore> commandBuffer) commandBuffer.invoke(ref, event);
    }
}
