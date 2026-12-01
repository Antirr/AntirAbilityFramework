package me.antir.abilityframework.builtin.ability.data.standing;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.values.Value;

import javax.annotation.Nullable;

/**
 * The bodies of every authored {@code Task}, by {@code abilityId#Id} key. Same lifetime rules as
 * {@link PulseDefs}.
 */
public final class TaskDefs
{
    /**
     * @param name the authored {@code Id}, for diagnostics
     * @param seconds duration; re-evaluated at the head when {@code reclock} is set
     * @param reclock re-quote the duration when the row reaches the head, after {@code onStart}
     * @param onStart runs as the row reaches the head (by convention, the price); a stop drops the
     *                row and runs {@code onFail}
     * @param onComplete the work landing
     * @param onFail runs when a start was refused, in the refusing context
     * @param onCancel runs when the row is removed before landing (the refund)
     */
    public record TaskDef(String name, Value seconds, boolean reclock, ActionList onStart,
                          ActionList onComplete, ActionList onFail, ActionList onCancel)
    {
        public TaskDef
        {
            onStart = onStart != null ? onStart : ActionList.EMPTY;
            onComplete = onComplete != null ? onComplete : ActionList.EMPTY;
            onFail = onFail != null ? onFail : ActionList.EMPTY;
            onCancel = onCancel != null ? onCancel : ActionList.EMPTY;
        }
    }

    private static final Object2ObjectMap<String, TaskDef> DEFS = new Object2ObjectOpenHashMap<>();

    private TaskDefs() {}

    public static String key(String abilityId, String id) {
        return abilityId + "#" + id;
    }

    /** The {@code Id} half of a key. */
    public static String idOf(@Nullable String key)
    {
        if (key == null) return "";
        int hash = key.indexOf('#');
        return hash < 0 ? key : key.substring(hash + 1);
    }

    public static synchronized void define(String key, TaskDef def)
    {
        if (key == null || key.isEmpty() || def == null) return;
        DEFS.put(key, def);
    }

    /** Null when nothing claims the key. */
    @Nullable
    public static synchronized TaskDef of(@Nullable String key) {
        return key == null ? null : DEFS.get(key);
    }
}
