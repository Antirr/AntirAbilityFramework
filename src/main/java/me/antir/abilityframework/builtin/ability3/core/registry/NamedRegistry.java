package me.antir.abilityframework.builtin.ability3.core.registry;

import me.antir.abilityframework.builtin.ability3.core.spawn.SpawnStrategies;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A flat name → instance registry for strategy vocabularies whose entries are singletons
 * authored as bare strings ({@code "Placement": "LookPoint"}) rather than "Type"-dispatched
 * objects. The name space is open: content plugins register their own strategies (see
 * {@link SpawnStrategies}) and abilities reference them
 * by name through {@code LinkedStrategy.codec}, which resolves at link-time decode.
 * Names are verbatim/case-sensitive, like every other id in the framework.
 */
public final class NamedRegistry<T>
{
    private final String kind;
    private final Map<String, T> byName = new ConcurrentHashMap<>();

    public NamedRegistry(String kind) {
        this.kind = kind;
    }

    /** What this registry holds ("Placement", "CapPolicy", ...) — used in link errors. */
    public String kind() {
        return kind;
    }

    public void register(String name, T impl) {
        byName.put(name, impl);
    }

    public void unregister(String name) {
        byName.remove(name);
    }

    public T get(String name) {
        return name != null ? byName.get(name) : null;
    }

    public Set<String> names() {
        return byName.keySet();
    }

    /** The registered name of an instance (identity scan; registries are tiny), or null. */
    public String nameOf(T impl)
    {
        for (Map.Entry<String, T> entry : byName.entrySet())
            if (entry.getValue() == impl) return entry.getKey();
        return null;
    }
}
