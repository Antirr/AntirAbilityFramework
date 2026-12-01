package me.antir.abilityframework.builtin.archetype.data;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeService;
import me.antir.abilityframework.builtin.archetype.api.events.ArchetypeEvents;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeSlotSystem;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A mutually-exclusive archetype slot on an entity — Race, Faction, Grade, Class, Innate Technique.
 *
 * <p>An entity holds at most one archetype per slot, and swapping it is always the same three
 * steps: revoke the old archetype, write the new index to wherever the game module stores it,
 * grant the new archetype. {@link ArchetypeSlotSystem} performs those steps for every registered
 * slot, so a game module adding a new identity axis writes a slot descriptor instead of another
 * event class plus another near-identical {@code EntityEventSystem}.
 *
 * <p>A slot carries three things:
 * <ul>
 *   <li>{@link #getArchetypeType()} — the {@link IArchetype} subtype this slot accepts. An index
 *       pointing at anything else is ignored rather than granted, which is what stops a
 *       {@code /grade set limitless} from installing a technique in the grade slot.</li>
 *   <li>{@link IndexAccessor} — where the current index lives (a field on a game component). Slots
 *       whose membership is implied by {@code ArchetypeComponent} alone can use
 *       {@link IndexAccessor#derived} and skip the write entirely.</li>
 *   <li>An optional {@link ChangeHook} — module-specific work that needs the old and new index
 *       together (a promotion message, a reputation seed, a dependent slot re-resolve). This runs
 *       after the grant, so it observes the fully-applied new identity.</li>
 * </ul>
 *
 * <p>Register instances with {@link ArchetypeSlots#register} once at startup and hold the returned
 * reference in a {@code static final} field — dispatching a change is then
 * {@code ArchetypeService.changeSlot(MySlots.GRADE, newIndex, ref, store)}.
 */
public final class ArchetypeSlot
{
    /**
     * Reads and writes the entity's current index for a slot.
     *
     * <p>Reads take a {@link Store} so a change can be dispatched from anywhere (a command, a UI
     * page) without a {@link CommandBuffer} in hand. Writes take the command buffer because
     * {@code Store.putComponent} is illegal inside a system tick — use
     * {@code cmd.ensureAndGetComponent}.
     */
    public interface IndexAccessor
    {
        /** Current archetype index for this slot, or {@code -1} if the slot is empty or its storage is absent. */
        int get(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store);

        /** Writes the new index. A {@code < 0} index clears the slot. */
        void set(int index, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd);

        /**
         * An accessor for slots with no dedicated storage — membership is already recorded on
         * {@code ArchetypeComponent} by the grant, so there is nothing extra to write.
         * {@code reader} supplies the current index by scanning that component.
         */
        static IndexAccessor derived(@Nonnull IndexReader reader)
        {
            return new IndexAccessor()
            {
                @Override
                public int get(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store) {
                    return reader.get(ref, store);
                }

                @Override
                public void set(int index, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd) {}
            };
        }
    }

    /** The read half of an {@link IndexAccessor}, split out so {@link IndexAccessor#derived} takes a lambda. */
    @FunctionalInterface
    public interface IndexReader
    {
        int get(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store);
    }

    /** Module-specific work run after a slot change has been fully applied. */
    public interface ChangeHook
    {
        void afterChange(@Nonnull ArchetypeEvents.Changed event, @Nonnull Ref<EntityStore> ref,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd);
    }

    @Nonnull private final String id;
    @Nonnull private final Class<? extends IArchetype> archetypeType;
    @Nonnull private final IndexAccessor accessor;
    @Nullable private final ChangeHook afterChange;

    private ArchetypeSlot(@Nonnull String id, @Nonnull Class<? extends IArchetype> archetypeType,
                          @Nonnull IndexAccessor accessor, @Nullable ChangeHook afterChange)
    {
        this.id = id;
        this.archetypeType = archetypeType;
        this.accessor = accessor;
        this.afterChange = afterChange;
    }

    public static ArchetypeSlot of(@Nonnull String id, @Nonnull Class<? extends IArchetype> archetypeType, @Nonnull IndexAccessor accessor) {
        return new ArchetypeSlot(id, archetypeType, accessor, null);
    }

    public static ArchetypeSlot of(@Nonnull String id, @Nonnull Class<? extends IArchetype> archetypeType,
                                   @Nonnull IndexAccessor accessor, @Nullable ChangeHook afterChange) {
        return new ArchetypeSlot(id, archetypeType, accessor, afterChange);
    }

    @Nonnull
    public String getId() {
        return id;
    }

    @Nonnull
    public Class<? extends IArchetype> getArchetypeType() {
        return archetypeType;
    }

    /** {@code true} if {@code archetype} is the subtype this slot accepts. */
    public boolean accepts(@Nullable IArchetype archetype) {
        return archetype != null && archetypeType.isInstance(archetype);
    }

    /** Resolves {@code index} to an archetype, or {@code null} if it is unset or of the wrong type for this slot. */
    @Nullable
    public IArchetype resolve(int index)
    {
        if (index < 0) return null;
        IArchetype archetype = ArchetypeService.get(index);
        return accepts(archetype) ? archetype : null;
    }

    public int getIndex(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store) {
        return accessor.get(ref, store);
    }

    public void setIndex(int index, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd) {
        accessor.set(index, ref, store, cmd);
    }

    public void runAfterChange(@Nonnull ArchetypeEvents.Changed event, @Nonnull Ref<EntityStore> ref,
                        @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        if (afterChange != null) afterChange.afterChange(event, ref, store, cmd);
    }

    @Override
    public String toString() {
        return "ArchetypeSlot[" + id + "]";
    }
}
