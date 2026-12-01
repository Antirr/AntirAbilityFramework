package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityRecordsComponent;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;

import javax.annotation.Nonnull;

/** Lifecycle systems for {@link AbilityDataComponent} and {@link AbilityRecordsComponent}: charge decay and death sweeps. */
public final class AbilityDataSystems
{
    private AbilityDataSystems() {}

    /** Installs the sweeps. Must run after the module has registered the data component. */
    public static void register(com.hypixel.hytale.component.ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new Death());
        entityRegistry.registerSystem(new RecordDeath());
        entityRegistry.registerSystem(new Decay());
    }

    /**
     * Runs a standing charge's decay clock (armed by
     * {@link me.antir.abilityframework.builtin.ability.data.actions.phase.Charge}). At zero it drops one
     * whole step and re-arms from the group's step length, so a chant reads 3, 2, 1, never a fraction.
     *
     * <ul>
     * <li>Counts down seconds-left instead of storing a deadline tick: the data component holds floats,
     *     and a tick in a float loses precision on an old world.</li>
     * <li>Every tick, not staggered, because a HUD may be showing the countdown.</li>
     * </ul>
     */
    public static final class Decay extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(AbilityDataComponent.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            AbilityDataComponent data = chunk.getComponent(entityIdx, AbilityDataComponent.getComponentType());
            if (data == null) return;

            // Walks the entity's own sparse key map rather than every registered group. Backwards,
            // because clearing a group swaps the last entry into the hole.
            for (int i = data.count() - 1; i >= 0; i--)
            {
                int group = ChargeGroups.groupOfKey(data.keyIdAt(i));
                if (group >= 0) decay(data, group, data.valueAt(i), deltaTime);
            }
        }
        /** One group's staircase. */
        private static void decay(AbilityDataComponent data, int group, float charge, float deltaTime)
        {
            if (charge <= 0.0f) return;

            // No staircase (no authored Decay): the charge stands until spent or put down.
            DataKey stepKey = ChargeGroups.step(group);
            DataKey leftKey = ChargeGroups.left(group);
            if (stepKey == null || leftKey == null) return;

            float step = data.get(stepKey);
            if (step <= 0.0f) return;

            float left = data.get(leftKey) - deltaTime;
            if (left > 0.0f)
            {
                data.set(leftKey, left);
                return;
            }

            // The last step clears the staircase too (ChargeGroups.clear).
            charge -= 1.0f;
            if (charge <= 0.0f)
            {
                ChargeGroups.clear(data, group);
                return;
            }

            data.set(ChargeGroups.charge(group), charge);
            // Carry the overshoot so a late tick is late for the next step too.
            data.set(leftKey, Math.max(0.0f, step + left));
        }
    }

    /**
     * Empties the keys that belong to one life ({@link DataKey.Lifetime}) when their holder dies; a
     * non-persisted key would otherwise survive death and only empty on relog. Mutates in place so the
     * persistent keys beside them survive.
     */
    public static final class Death extends DeathSystems.OnDeathSystem
    {
        @Nonnull
        private final Query<EntityStore> query = Archetype.of(AbilityDataComponent.getComponentType());

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return this.query;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death,
                                     @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            AbilityDataComponent data = store.getComponent(ref, AbilityDataComponent.getComponentType());
            if (data == null) return;

            data.clearOnDeath();
        }
    }

    /**
     * The same sweep for {@link AbilityRecordsComponent}. A separate system so each is queried on the
     * component it empties.
     */
    public static final class RecordDeath extends DeathSystems.OnDeathSystem
    {
        @Nonnull
        private final Query<EntityStore> query = Archetype.of(AbilityRecordsComponent.getComponentType());

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return this.query;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death,
                                     @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            AbilityRecordsComponent records = store.getComponent(ref, AbilityRecordsComponent.getComponentType());
            if (records == null) return;

            records.clearOnDeath();
        }
    }
}
