package me.antir.abilityframework.builtin.archetype.api.events;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.CancellableEcsEvent;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeMembershipSystem;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeService;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeXpSystem;
import me.antir.abilityframework.builtin.archetype.data.IArchetype;
import me.antir.abilityframework.builtin.archetype.data.ArchetypeSlot;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeSlotSystem;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeReapplySystem;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public final class ArchetypeEvents
{
    private ArchetypeEvents() {}

    /**
     * Fired when a mutually-exclusive {@link ArchetypeSlot} swaps from one archetype to another —
     * a race change, a promotion, a technique being granted or cleared.
     *
     * <p>One event type covers every slot because the ECS dispatches on the exact runtime class
     * ({@code ComponentRegistry.getEntityEventTypeForClass}) with no superclass walk: a per-slot
     * subclass could not be observed by a listener registered on a shared base, so slot identity
     * has to travel as data. Listeners interested in one axis compare {@link #slot} against the
     * constant they registered:
     *
     * <pre>{@code
     * if (event.slot != ArcaneSlots.GRADE) return;
     * }</pre>
     *
     * <p>Distinct from {@link Granted}/{@link Revoked}, which fire per archetype during the swap:
     * a slot change is atomic, and consumers that compute a delta (a promotion vs demotion
     * message, a world-population tally) need the old and new index in the same callback.
     *
     * <p>Dispatch via {@link ArchetypeService#changeSlot}; applied by {@link ArchetypeSlotSystem}.
     * Cancelling it before that system runs skips the whole swap.
     */
    public static class Changed extends CancellableEcsEvent
    {
        @Nonnull public final ArchetypeSlot slot;

        /** Previous archetype index, or {@code -1} if the slot was empty. */
        public final int oldIndex;

        /** New archetype index, or {@code -1} if the slot is being cleared. */
        public final int newIndex;

        public Changed(@Nonnull ArchetypeSlot slot, int oldIndex, int newIndex)
        {
            this.slot = slot;
            this.oldIndex = oldIndex;
            this.newIndex = newIndex;
        }

        /** The outgoing archetype, or {@code null} if the slot was empty or held a foreign type. */
        @Nullable
        public IArchetype oldArchetype() {
            return slot.resolve(oldIndex);
        }

        /** The incoming archetype, or {@code null} if the slot is being cleared. */
        @Nullable
        public IArchetype newArchetype() {
            return slot.resolve(newIndex);
        }

        /** {@code true} if the slot had no archetype before this change. */
        public boolean isFirstAssignment() {
            return oldIndex < 0;
        }

        /** {@code true} if the slot is being emptied rather than swapped. */
        public boolean isCleared() {
            return newIndex < 0;
        }
    }

    /**
     * Fired to recompute the effects of whatever already occupies a {@link ArchetypeSlot}, without
     * changing the slot's index or its {@code ArchetypeComponent} membership — revoke then re-grant
     * the same archetype.
     *
     * <p>Exists because archetype effects are written into stores an archetype does not own
     * ({@code EntityStatMap} modifiers, {@code EntityAttributeMap} modifiers), and those stores are
     * cleared out from under it by things that know nothing about archetypes — a respawn cleanup, a
     * death handler, a save/load round trip that drops session state. A slot the entity still holds
     * then reads as granted while none of its bonuses are actually installed, and nothing ever puts
     * them back: {@code onGranted} only runs on a change, and there is no change left to make.
     *
     * <p>Dispatched by {@link ArchetypeService#reapplySlot(ArchetypeSlot, Ref, Store)}; applied by
     * {@link ArchetypeReapplySystem}. Callers that already
     * hold a {@code CommandBuffer} should call
     * {@link ArchetypeService#reapplySlot(ArchetypeSlot, Ref, Store, CommandBuffer)} directly
     * instead — the event exists for the ones that don't (join hooks, UI callbacks, commands).
     *
     * <p>Deliberately not a {@link Changed} with {@code oldIndex == newIndex}: that would run the
     * slot's change hook, and a re-apply is not a change — grade would announce a promotion on every
     * login.
     */
    public static class Reapply extends CancellableEcsEvent
    {
        @Nonnull public final ArchetypeSlot slot;

        public Reapply(@Nonnull ArchetypeSlot slot) {
            this.slot = slot;
        }
    }

    /**
     * Requests that a single archetype be granted to or revoked from an entity, outside the
     * mutually-exclusive {@link ArchetypeSlot} machinery.
     *
     * <p>A slot holds one occupant, so {@link Changed} cannot express "keep what you have and add
     * this too" — which is exactly what an entity carrying several archetypes of the same kind needs
     * (two innate techniques, a stack of learned classes). This event is the additive counterpart:
     * it touches one index and leaves every other membership alone.
     *
     * <p>Exists as an event for the same reason as {@link Reapply}: {@code onGranted}/
     * {@code onRevoked} need a {@link CommandBuffer}, and the callers that add or drop a single
     * archetype (a command, a UI callback, a quest reward) sit outside any system and cannot obtain
     * one. Callers that already hold a buffer should call
     * {@link ArchetypeService#grant(IArchetype, Ref, Store, CommandBuffer)}
     * directly instead.
     *
     * <p>Dispatched by {@link ArchetypeService#grant(IArchetype, Ref, Store)} and
     * {@link ArchetypeService#revoke(IArchetype, Ref, Store)}; applied by
     * {@link ArchetypeMembershipSystem}, which fires the
     * matching {@link Granted}/{@link Revoked} notification once the work is done.
     */
    public static class MembershipRequest extends CancellableEcsEvent
    {
        /** Archetype index being added or dropped. */
        public final int index;

        /** {@code true} to grant, {@code false} to revoke. */
        public final boolean grant;

        public MembershipRequest(int index, boolean grant)
        {
            this.index = index;
            this.grant = grant;
        }

        /** The archetype this request targets, or {@code null} if the index is not registered. */
        @Nullable
        public IArchetype archetype() {
            return ArchetypeService.get(index);
        }
    }

    public static class Granted extends CancellableEcsEvent
    {
        public final int index;
        public final IArchetype archetype;

        public Granted(int index, @Nonnull IArchetype archetype)
        {
            this.index = index;
            this.archetype = archetype;
        }
    }

    public static class Revoked extends CancellableEcsEvent
    {
        public final int index;
        public final IArchetype archetype;

        public Revoked(int index, @Nonnull IArchetype archetype)
        {
            this.index = index;
            this.archetype = archetype;
        }
    }

    /**
     * Requests that mastery XP be added to (or, with a negative amount, taken from) an archetype the
     * entity already holds.
     *
     * <p>Same reason as {@link Reapply} and {@link MembershipRequest}: crossing a level boundary runs
     * {@link IArchetype#onMasteryLevelUp}, which needs a {@link CommandBuffer}, and the callers that
     * award XP outside a system (a command, a quest completion, a UI grant) have none. Callers that
     * already hold a buffer should use
     * {@link ArchetypeService#addXp(IArchetype, int, Ref, Store, CommandBuffer)} directly.
     *
     * <p>Applied by {@link ArchetypeXpSystem}.
     */
    public static class XpRequest extends CancellableEcsEvent
    {
        /** Archetype index receiving the XP. */
        public final int index;

        /** XP delta — negative removes. */
        public final int amount;

        public XpRequest(int index, int amount)
        {
            this.index = index;
            this.amount = amount;
        }

        /** The archetype this request targets, or {@code null} if the index is not registered. */
        @Nullable
        public IArchetype archetype() {
            return ArchetypeService.get(index);
        }
    }

    public static class MasteryLevelUp extends CancellableEcsEvent
    {
        public final int index;
        public final IArchetype archetype;
        public final int oldLevel;
        public final int newLevel;

        public MasteryLevelUp(int index, @Nonnull IArchetype archetype, int oldLevel, int newLevel)
        {
            this.index = index;
            this.archetype = archetype;
            this.oldLevel = oldLevel;
            this.newLevel = newLevel;
        }
    }
}
