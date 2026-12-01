package me.antir.abilityframework.builtin.ability7.core.progression;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.AbilityProgress;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * One condition in an ability's {@code Unlock.Requires}, asked outside any cast. One immutable
 * instance per authored entry, shared by every entity; whatever it needs about the entity comes in the
 * {@link Check}.
 *
 * <p>A host mod adds kinds through {@code Ability7.extensions().requirement("Grade", Grade::compile)}
 * before assets load; the entry {@code { "Grade": { ... } }} then reaches that compiler.
 */
public interface Requirement
{
    boolean met(Check check);

    /** A short player-facing phrase ({@code "Pull Orb level 5"}) for {@code /a7 unlocks}, or null. */
    @Nullable
    default String describe() {
        return null;
    }

    /** Turns an entry's body into a requirement; report problems through {@code linker.error} and return null. */
    @FunctionalInterface
    interface Compiler
    {
        @Nullable
        Requirement compile(BsonValue body, Linker linker);
    }

    /** The entity being asked about. {@code set} is null before it has learned anything. */
    final class Check
    {
        public Store<EntityStore> store;
        public ComponentAccessor<EntityStore> access;
        public Ref<EntityStore> ref;
        @Nullable
        public AbilitySet set;
        @Nullable
        public AbilityProgress progress;
        public long now;

        public Check begin(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                           @Nullable AbilitySet set, @Nullable AbilityProgress progress)
        {
            this.store = store;
            this.access = access;
            this.ref = ref;
            this.set = set;
            this.progress = progress;
            this.now = store.getExternalData().getWorld().getTick();
            return this;
        }

        /** The level of a learned ability, 0 when it is not learned. */
        public int level(String abilityId)
        {
            int slot = set != null ? set.slotOf(abilityId) : -1;
            if (slot >= 0) return set.get(slot).level;
            // An id this framework has never heard of may be a gen-4 ability (a technique gated on Reverse Cursed
            // Technique): its library row answers, so a gate can span both generations while they coexist.
            if (me.antir.abilityframework.builtin.ability.npc.NpcAbility7.owns(abilityId)) return 0;
            var type = AbilityStorageComponent.getComponentType();
            AbilityStorageComponent storage = type != null && ref.isValid() ? access.getComponent(ref, type) : null;
            var row = storage != null ? storage.getRow(abilityId) : null;
            return row != null ? row.level() : 0;
        }
    }
}
