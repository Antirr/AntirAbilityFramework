package me.antir.abilityframework.builtin.ability.data.keys;

import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;

import java.util.Arrays;

/**
 * Change notification for registered keys, so UI or host code can react to writes without appearing
 * in an ability file. Registered at module setup; copy-on-write arrays keep the notify path to one
 * array load and a length check.
 */
public final class DataObservers
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    @FunctionalInterface
    public interface Listener
    {
        /** Composed values; {@code after} is already clamped. */
        void changed(AbilityContext context, DataKey key, float before, float after);
    }

    private static final Listener[] NO_LISTENERS = new Listener[0];

    /** Indexed by key id; a key with no observers holds {@link #NO_LISTENERS}. */
    private static volatile Listener[][] byKey = new Listener[0][];

    private DataObservers() {}

    /** Registers a listener for one key. Call at module setup. */
    public static synchronized void register(DataKey key, Listener listener)
    {
        if (key == null || listener == null) return;

        int id = key.id();
        Listener[][] grown = byKey;
        if (id >= grown.length)
        {
            grown = Arrays.copyOf(byKey, id + 1);
            for (int i = 0; i < grown.length; i++)
            {
                if (grown[i] == null) grown[i] = NO_LISTENERS;
            }
        }
        else grown = grown.clone();

        Listener[] existing = grown[id];
        Listener[] appended = Arrays.copyOf(existing, existing.length + 1);
        appended[existing.length] = listener;
        grown[id] = appended;
        byKey = grown;
    }

    /** Whether anything is listening; checked before a write bothers composing an old value. */
    public static boolean isEmpty(DataKey key)
    {
        Listener[][] snapshot = byKey;
        int id = key.id();
        return id >= snapshot.length || snapshot[id].length == 0;
    }

    /** Fires every listener for a key. A listener that throws is logged and skipped, never breaking the cast. */
    public static void changed(AbilityContext context, DataKey key, float before, float after)
    {
        Listener[][] snapshot = byKey;
        int id = key.id();
        if (id >= snapshot.length) return;

        for (Listener listener : snapshot[id])
        {
            try
            {
                listener.changed(context, key, before, after);
            }
            catch (RuntimeException e)
            {
                LOGGER.atWarning().withCause(e).log("data observer for '%s' threw; skipping it", key.name());
            }
        }
    }
}
