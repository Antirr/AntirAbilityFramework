package me.antir.abilityframework.builtin.archetype.api;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.unlock.Signals;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocking;
import me.antir.abilityframework.builtin.archetype.data.ArchetypeSlot;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * How an archetype change reaches the gen-4 unlock layer.
 *
 * <p>Two kinds, because gates ask two different questions about an identity and only one of them
 * names an archetype:
 *
 * <ul>
 *   <li>{@code Archetype:<id>} — "do they hold Limitless", "are they Grade Two", "what is their
 *       Limitless mastery level". Raised by {@link ArchetypeService#grant},
 *       {@link ArchetypeService#revoke}, and by an XP award that moved a mastery level.</li>
 *   <li>{@code ArchetypeSlot:<slotId>} — "are they at least Grade Two". A ladder comparison cannot
 *       name the archetype that would satisfy it, so it watches the SLOT and is re-tested whenever
 *       that axis moves. Raised by {@code ArchetypeSlotSystem} once the swap is fully applied.</li>
 * </ul>
 *
 * <p>A requirement declares whichever it depends on through {@code IRequirement.collectSignals};
 * this side never learns that anything is listening. Raising a signal nothing watches costs one
 * intern-table lookup that misses — {@link Signals#indexOf} mints nothing — so grant and revoke pay
 * effectively nothing in a build with no archetype-gated content.
 *
 * <h2>Why the archetype module knows about the ability module at all</h2>
 * It is the same seam the witness sub-module uses: the concept's owner registers the requirement
 * kind and raises the signal, and the {@code ability} package compiles against neither. Nothing here
 * is reachable unless a gate actually interned the name, so the coupling is a compile-time import
 * and not a runtime dependency — an archetype grant in a world with the ability module disabled
 * walks the same short-circuit as one with no gates authored.
 */
public final class ArchetypeSignals
{
    /** Signal kind for "this specific archetype was granted, revoked, or levelled". */
    public static final String ARCHETYPE = "Archetype";

    /** Signal kind for "whatever occupies this identity axis has changed". */
    public static final String SLOT = "ArchetypeSlot";

    private ArchetypeSignals() {}

    /** The signal a requirement naming one archetype watches. */
    @Nonnull
    public static String of(@Nonnull String archetypeId) {
        return Signals.of(ARCHETYPE, archetypeId);
    }

    /** The signal a requirement comparing a whole axis watches. */
    @Nonnull
    public static String slot(@Nonnull String slotId) {
        return Signals.of(SLOT, slotId);
    }

    @Nonnull
    public static String slot(@Nonnull ArchetypeSlot slot) {
        return slot(slot.getId());
    }

    /**
     * Wakes every gate watching {@code signal} on this entity.
     *
     * @param access the enclosing system's {@code CommandBuffer}, or a {@code Store} outside one
     * @return whether anything opened
     */
    public static boolean raise(@Nonnull ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, @Nonnull String signal)
    {
        if (ref == null || !ref.isValid()) return false;
        return Unlocking.raise(access, ref, tickOf(ref), signal);
    }

    /** {@link #raise} for the {@code Archetype:<id>} form. */
    public static boolean archetypeChanged(@Nonnull ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, @Nullable String archetypeId)
    {
        if (archetypeId == null || archetypeId.isEmpty()) return false;
        return raise(access, ref, of(archetypeId));
    }

    /** {@link #raise} for the {@code ArchetypeSlot:<id>} form. */
    public static boolean slotChanged(@Nonnull ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, @Nullable ArchetypeSlot slot)
    {
        if (slot == null) return false;
        return raise(access, ref, slot(slot));
    }

    /**
     * The entity's own world clock.
     *
     * <p>Read off the subject rather than threaded through every caller: an archetype grant reaches
     * here from a command, a UI page and three ECS systems, and none of them has a tick in hand for
     * any other reason.
     */
    private static long tickOf(@Nonnull Ref<EntityStore> ref)
    {
        Store<EntityStore> store = ref.getStore();
        return store != null ? store.getExternalData().getWorld().getTick() : 0L;
    }
}
