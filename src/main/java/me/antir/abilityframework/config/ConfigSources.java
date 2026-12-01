package me.antir.abilityframework.config;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every config file any loaded plugin has offered to the shared editor.
 *
 * <p>The editor pages read nothing but this: give it a registration and the file appears in
 * {@code /aafconfig} and in every host menu that renders the same views, with its own sections, its
 * own icons and its own save path. Nothing enumerates configs by itself, because the engine cannot:
 * {@code Config} keeps its codec private and {@code PluginBase} keeps its config list private, so a
 * config that does not register here is invisible to the editor.
 *
 * <p>Registration order is kept. A host that wants a different order groups its sections instead
 * (see {@link ConfigGroups}), which is the axis an operator actually navigates by.
 */
public final class ConfigSources
{
    private ConfigSources() { }

    @Nonnull private static final Map<String, ConfigSource<?>> BY_ID = new ConcurrentHashMap<>();
    @Nonnull private static final List<String> ORDER = new ArrayList<>();

    /**
     * Adds a source, replacing any earlier one with the same id.
     *
     * <p>Replacing rather than refusing: a module reloaded in place would otherwise leave the editor
     * holding a supplier for a dead instance, which is the one failure that cannot be seen from the
     * page it breaks.
     */
    public static void register(@Nonnull ConfigSource<?> source)
    {
        synchronized (ORDER)
        {
            if (BY_ID.put(source.id(), source) == null) ORDER.add(source.id());
        }
    }

    @Nullable
    public static ConfigSource<?> get(@Nonnull String id) {
        return BY_ID.get(id);
    }

    /** Every registered source, in registration order. */
    @Nonnull
    public static List<ConfigSource<?>> all()
    {
        synchronized (ORDER)
        {
            List<ConfigSource<?>> out = new ArrayList<>(ORDER.size());
            for (String id : ORDER)
            {
                ConfigSource<?> source = BY_ID.get(id);
                if (source != null) out.add(source);
            }
            return out;
        }
    }

    public static boolean isEmpty() {
        return BY_ID.isEmpty();
    }
}
