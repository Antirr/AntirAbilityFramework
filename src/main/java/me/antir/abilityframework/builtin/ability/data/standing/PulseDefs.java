package me.antir.abilityframework.builtin.ability.data.standing;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;

import javax.annotation.Nullable;

/**
 * The bodies of every authored {@code Pulse}, by the {@code abilityId#Id} key an entity's row stores.
 *
 * <ul>
 * <li>Rows store the key, not the lists: they outlive casts, sessions and reloads, and a reload
 *     rebinds every live row. A key that resolves to null (ability deleted) makes the sweep drop the
 *     row.</li>
 * <li>Filled as each ability compiles, not installed wholesale; re-defining a key replaces it.</li>
 * </ul>
 */
public final class PulseDefs
{
    /**
     * @param name the authored {@code Id}, for diagnostics
     * @param body the beat; a stop in here (unpaid cost, refused guard) ends the pulse
     * @param onStop runs once in the same context just before the row is dropped
     */
    public record PulseDef(String name, ActionList body, ActionList onStop)
    {
        public PulseDef
        {
            body = body != null ? body : ActionList.EMPTY;
            onStop = onStop != null ? onStop : ActionList.EMPTY;
        }
    }

    private static final Object2ObjectMap<String, PulseDef> DEFS = new Object2ObjectOpenHashMap<>();

    private PulseDefs() {}

    /** Qualified by ability so two techniques may reuse an {@code Id}. */
    public static String key(String abilityId, String id) {
        return abilityId + "#" + id;
    }

    public static synchronized void define(String key, PulseDef def)
    {
        if (key == null || key.isEmpty() || def == null) return;
        DEFS.put(key, def);
    }

    /** Null when nothing claims the key (a deleted or renamed ability). */
    @Nullable
    public static synchronized PulseDef of(@Nullable String key) {
        return key == null ? null : DEFS.get(key);
    }
}
