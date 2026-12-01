package me.antir.abilityframework.builtin.minigame.data;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Maps a {@link MinigameSpec#kind} to the {@link MinigameHandler} that resolves it. Content plugins
 * register their handler once at boot (e.g. {@code MinigameRegistry.register("bench", ...)}); the
 * driver looks it up when a run completes. Concurrent because registration happens at plugin enable
 * while lookups happen on the world thread.
 */
public final class MinigameRegistry
{
    private static final Map<String, MinigameHandler> HANDLERS = new ConcurrentHashMap<>();

    private MinigameRegistry() {}

    public static void register(String kind, MinigameHandler handler)
    {
        HANDLERS.put(kind, handler);
    }

    @Nullable
    public static MinigameHandler get(String kind)
    {
        return kind == null ? null : HANDLERS.get(kind);
    }
}
