package me.antir.abilityframework.builtin.ability.data.fx;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * Global developer switches for the animation layer: a live trace of every play, stage and packet
 * (to the entity's chat and the log), and an override for how a clip is cleared. Both default off.
 */
public final class AnimationDebug
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** How a clip's clear empties the slot. */
    public enum ClearMode
    {
        /** Blend through the neutral pose, then release the slot shortly after. The default. */
        Auto,
        /** One bare stop, as the engine's PlayAnimationEffect does. */
        StopOnly,
        /** The neutral clip only, left parked in the slot. */
        IdleOnly,
        /** Arm the clear, then do nothing when it comes due. */
        None
    }

    private static volatile boolean trace;
    private static volatile ClearMode clearMode = ClearMode.Auto;

    private AnimationDebug() {}

    public static boolean tracing() {
        return trace;
    }

    public static void setTracing(boolean tracing) {
        trace = tracing;
    }

    public static ClearMode clearMode() {
        return clearMode;
    }

    public static void setClearMode(ClearMode mode) {
        clearMode = mode != null ? mode : ClearMode.Auto;
    }

    /** Logs one animation event, and echoes it to the entity's own chat if it is a player. */
    public static void trace(ComponentAccessor<EntityStore> store, @Nullable Ref<EntityStore> who, String message)
    {
        if (!trace) return;

        LOGGER.atInfo().log("[anim] %s", message);
        if (who == null || !who.isValid()) return;

        PlayerRef player = store.getComponent(who, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw("[anim] " + message));
    }
}
