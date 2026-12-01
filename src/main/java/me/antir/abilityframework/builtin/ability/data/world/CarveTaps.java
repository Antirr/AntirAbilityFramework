package me.antir.abilityframework.builtin.ability.data.world;

import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.World;
import it.unimi.dsi.fastutil.longs.LongSet;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Listeners for the whole volume a destructive block op swept, not just the world blocks it found there.
 *
 * <p>A carve reads the world to decide what to break, so anything occupying that space that is not a world block (a
 * piece of terrain riding in its own chunk grid, say) is invisible to it. A tap receives every position the op's shape
 * covered, inside its reach limits and before the world-block filter, packed with {@link Blocks#pack}, and can break
 * whatever of its own sits there.
 *
 * <p>Fired on the world thread from inside an ability op, so during store processing: a tap must only record what it
 * was given and act on it later (a world task or its own tick), never add or remove entities on the spot.
 */
public final class CarveTaps
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    @FunctionalInterface
    public interface Tap
    {
        void carved(World world, LongSet positions);
    }

    private static final List<Tap> TAPS = new CopyOnWriteArrayList<>();

    private CarveTaps() {}

    public static void register(Tap tap) {
        TAPS.add(tap);
    }

    /** Whether anything listens; ops skip gathering the swept volume otherwise. */
    public static boolean active() {
        return !TAPS.isEmpty();
    }

    public static void fire(World world, LongSet positions)
    {
        if (positions.isEmpty()) return;
        for (Tap tap : TAPS)
        {
            try
            {
                tap.carved(world, positions);
            }
            catch (RuntimeException e)
            {
                LOGGER.atWarning().withCause(e).log("[CarveTaps] a tap failed on %d positions", positions.size());
            }
        }
    }
}
