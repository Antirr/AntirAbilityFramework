package me.antir.abilityframework.builtin.archetype.data;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Registry of the {@link ArchetypeSlot}s a game module declares.
 *
 * <p>Slots are registered once at startup — hold the reference returned by {@link #register} in a
 * {@code static final} field and pass the object around; {@link #get(String)} exists for
 * commands and serialized data that only carry the slot id.
 *
 * <p>Registration is idempotent per id: re-registering an id replaces the previous descriptor,
 * so a module reload does not throw.
 */
public final class ArchetypeSlots
{
    private static final Map<String, ArchetypeSlot> SLOTS = new LinkedHashMap<>();

    private ArchetypeSlots() {}

    @Nonnull
    public static ArchetypeSlot register(@Nonnull ArchetypeSlot slot)
    {
        SLOTS.put(slot.getId(), slot);
        return slot;
    }

    @Nullable
    public static ArchetypeSlot get(@Nullable String id) {
        return id != null ? SLOTS.get(id) : null;
    }

    @Nonnull
    public static Collection<ArchetypeSlot> all() {
        return Collections.unmodifiableCollection(SLOTS.values());
    }
}
