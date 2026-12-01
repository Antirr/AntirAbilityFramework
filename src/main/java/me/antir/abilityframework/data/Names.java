package me.antir.abilityframework.data;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;


import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * A dense string intern table with a reverse lookup — one instance per id SPACE, so ability ids
 * and field names never share a numbering and each gets the full width the field-path packing gives it.
 *
 * <p>Distinct from the engine's global tag table ({@link Tags}) on
 * purpose: tags must agree with every asset in the game, whereas these ids are internal to the
 * value layer and want to stay small and dense so they pack.
 *
 * <p><b>Never persist an index.</b> Assignment is first-seen order and shifts whenever the asset
 * set changes. Persist the NAME and re-intern on load.
 */
public final class Names
{
    /** What {@link #indexOf} answers for a name that was never interned. */
    public static final int UNKNOWN = -1;

    private final String label;
    private final int capacity;
    private final Object2IntMap<String> byName = new Object2IntOpenHashMap<>();
    private final List<String> byIndex = new ArrayList<>();

    public Names(String label, int capacity)
    {
        this.label = label;
        this.capacity = capacity;
        this.byName.defaultReturnValue(UNKNOWN);
    }

    /** Interns a name, assigning the next index on first sight. Load-time only. */
    public synchronized int intern(String name)
    {
        int existing = this.byName.getInt(name);
        if (existing != UNKNOWN) return existing;

        int index = this.byIndex.size();
        if (index >= this.capacity)
        {
            throw new IllegalStateException(this.label + " intern table full (" + this.capacity
                + "); '" + name + "' cannot be assigned an index");
        }
        this.byName.put(name, index);
        this.byIndex.add(name);
        return index;
    }

    /** The index for a name without interning one, or {@link #UNKNOWN}. */
    public synchronized int indexOf(@Nullable String name) {
        return name == null ? UNKNOWN : this.byName.getInt(name);
    }

    /** The name behind an index, or {@code null}. Diagnostics only. */
    @Nullable
    public synchronized String name(int index) {
        return index >= 0 && index < this.byIndex.size() ? this.byIndex.get(index) : null;
    }

    public synchronized int size() {
        return this.byIndex.size();
    }

    /** Drops every assignment. Called on a full asset reload, never while programs are live. */
    public synchronized void clear()
    {
        this.byName.clear();
        this.byIndex.clear();
    }
}
