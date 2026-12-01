package me.antir.abilityframework.builtin.minigame.api;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.minigame.data.MinigameHandler;
import me.antir.abilityframework.builtin.minigame.data.MinigameSession;
import me.antir.abilityframework.builtin.minigame.data.MinigameSpec;
import me.antir.abilityframework.builtin.minigame.systems.MinigameDriverSystem;
import me.antir.abilityframework.builtin.minigame.systems.MinigameInputWatcher;
import me.antir.abilityframework.builtin.minigame.ui.MinigameHud;

import javax.annotation.Nonnull;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The front door for the generic timing minigame. Callers {@link #start} a run from a {@link MinigameSpec}
 * (the domain plugin having stashed its own context elsewhere and registered a {@link MinigameHandler}
 * under the spec's kind). Presses arrive via {@link MinigameInputWatcher}, rounds advance in
 * {@link MinigameDriverSystem}, and completion routes back through the handler.
 *
 * <p>{@link #isActive(UUID)} is a lock-free fast-path the packet watcher checks on the network thread so
 * it can ignore every non-participant without touching the component store.
 */
public final class MinigameApi
{
    /** Players with a live run — checked by the watcher before it marshals to the world thread. */
    private static final Set<UUID> ACTIVE = ConcurrentHashMap.newKeySet();

    private static final Random RNG = new Random();

    private MinigameApi() {}

    /** True while {@code uuid} has a running minigame (safe to call off the world thread). */
    public static boolean isActive(UUID uuid)
    {
        return uuid != null && ACTIVE.contains(uuid);
    }

    /**
     * Starts a run for the player. Returns {@code false} (starting nothing) if one is already running.
     * Must run on the world thread. Shows the HUD; {@link MinigameDriverSystem} takes over from here.
     */
    public static boolean start(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                                @Nonnull PlayerRef playerRef, @Nonnull MinigameSpec spec)
    {
        MinigameSession session = store.getComponent(ref, MinigameSession.getComponentType());
        if (session != null && session.isRunning()) return false;

        session = store.ensureAndGetComponent(ref, MinigameSession.getComponentType());
        session.start(spec, RNG);

        ACTIVE.add(playerRef.getUuid());

        Player player = store.getComponent(ref, Player.getComponentType());
        if (player != null) MinigameHud.show(player, playerRef, session);
        return true;
    }

    /** Removes the player from the active set (called by the driver when a run ends). */
    public static void markInactive(UUID uuid)
    {
        if (uuid != null) ACTIVE.remove(uuid);
    }
}
