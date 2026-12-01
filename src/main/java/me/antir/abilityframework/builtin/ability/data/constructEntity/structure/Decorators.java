package me.antir.abilityframework.builtin.ability.data.constructEntity.structure;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Code-registered shape generators a {@code Decorations} row can name. The framework registers none;
 * content plugins do.
 */
public final class Decorators
{
    /**
     * Where a generator's blocks go. Feeds a {@code BlockPlan}, so writes are paced, captured and
     * undoable like any other plan (never written straight to the world).
     */
    @FunctionalInterface
    public interface Sink
    {
        /** @param blockId never -1; skip roles that did not resolve */
        void set(int x, int y, int z, int blockId);
    }

    /**
     * What a generator knows about the structure it is decorating (resolved per cast).
     *
     * @param anchorX   the resolved, offset anchor
     * @param radius    the reference figure's resolved radius, or the largest in the structure
     * @param height    its resolved height
     * @param length    its resolved second horizontal extent
     * @param centreY   the structure's own centre height (not the anchor's)
     * @param thickness the reference figure's band thickness
     * @param octant    eighth turns about Y between the figures as written and as built
     */
    public record Frame(int anchorX, int anchorY, int anchorZ, float radius, float height,
                        float length, int centreY, int thickness, int octant) {}

    /**
     * One generator. Must be deterministic: re-planning re-runs decorations. For variety, hash the
     * anchor instead of drawing randomly.
     */
    public interface Decorator
    {
        void place(Decoration decoration, Frame frame, Sink sink);
    }

    private static final Map<String, Decorator> REGISTRY = new ConcurrentHashMap<>();

    private Decorators() {}

    public static void register(String id, Decorator decorator) {
        REGISTRY.put(id, decorator);
    }

    @Nullable
    public static Decorator get(@Nullable String id) {
        return id != null ? REGISTRY.get(id) : null;
    }

    public static boolean has(@Nullable String id) {
        return id != null && REGISTRY.containsKey(id);
    }

    public static String[] ids() {
        return REGISTRY.keySet().toArray(new String[0]);
    }
}
