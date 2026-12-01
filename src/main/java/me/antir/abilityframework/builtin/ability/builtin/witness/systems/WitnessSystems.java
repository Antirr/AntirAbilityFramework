package me.antir.abilityframework.builtin.ability.builtin.witness.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.builtin.witness.components.AbilityWitness;
import me.antir.abilityframework.builtin.ability.builtin.witness.Witnessing;
import me.antir.abilityframework.builtin.ability.builtin.witness.data.WitnessRule;
import me.antir.abilityframework.builtin.ability.builtin.witness.data.WitnessSource;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerLifetime;
import me.antir.abilityframework.builtin.ability.components.markers.MarkerSuppression;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.UUID;

/** The witness module's systems: per-type presence feeds and the death clear. */
public final class WitnessSystems
{
    private WitnessSystems() {}

    // ======================== INSTALLATION ========================
    /**
     * Installs the presence feed for one component type. Only {@code Witnessing.register} may call
     * this: a second feed for a type would double every sighting.
     */
    @Nonnull
    @SuppressWarnings({"deprecation", "removal"})
    public static <T extends Component<EntityStore>> PresenceFeed<T> installPresenceFeed(
        @Nonnull ComponentRegistryProxy<EntityStore> entityRegistry, @Nonnull ComponentType<EntityStore, T> componentType)
    {
        PresenceFeed<T> feed = new PresenceFeed<>(componentType);
        // ComponentRegistry keys systems by class and throws on a second instance, so a per-type system
        // needs the deprecated bypassClassCheck. See MarkerSystems.registerPerType for the caveats.
        entityRegistry.registerSystem(feed, true);
        return feed;
    }

    // ======================== PRESENCE FEED ========================
    /**
     * Reports every carrier of one component as a sighting, once a tick, for every rule naming that
     * type. The rule list is copy-on-write: written at setup, read every tick.
     */
    public static class PresenceFeed<T extends Component<EntityStore>> extends EntityTickingSystem<EntityStore>
    {
        @Nonnull
        private final ComponentType<EntityStore, T> componentType;
        @Nonnull
        private final Query<EntityStore> query;

        @Nonnull
        private volatile WitnessRule[] rules = Witnessing.NO_RULES;

        public PresenceFeed(@Nonnull ComponentType<EntityStore, T> componentType)
        {
            this.componentType = componentType;
            this.query = Archetype.of(componentType);
        }

        public synchronized void add(@Nonnull WitnessRule rule)
        {
            WitnessRule[] appended = Arrays.copyOf(this.rules, this.rules.length + 1);
            appended[this.rules.length] = rule;
            this.rules = appended;
        }

        /** Replaces the rule with the same name; false when there is none. */
        public synchronized boolean replace(@Nonnull WitnessRule rule)
        {
            for (int i = 0; i < this.rules.length; i++)
            {
                if (!this.rules[i].name().equals(rule.name())) continue;

                WitnessRule[] swapped = this.rules.clone();
                swapped[i] = rule;
                this.rules = swapped;
                return true;
            }
            return false;
        }

        public synchronized void remove(@Nonnull String ruleName)
        {
            for (int i = 0; i < this.rules.length; i++)
            {
                if (!this.rules[i].name().equals(ruleName)) continue;

                WitnessRule[] shrunk = new WitnessRule[this.rules.length - 1];
                System.arraycopy(this.rules, 0, shrunk, 0, i);
                System.arraycopy(this.rules, i + 1, shrunk, i, shrunk.length - i);
                this.rules = shrunk;
                return;
            }
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return this.query;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            WitnessRule[] snapshot = this.rules;
            if (snapshot.length == 0) return;

            T carried = archetypeChunk.getComponent(entityIdx, this.componentType);
            if (carried == null) return;

            Ref<EntityStore> carrier = archetypeChunk.getReferenceTo(entityIdx);
            for (WitnessRule rule : snapshot)
            {
                // A suppressed mark is carried but not in effect (WitnessRule.unlessSuppressed).
                String ward = rule.suppressedBy();
                if (ward != null && MarkerSuppression.isSuppressed(store, carrier, ward)) continue;

                UUID owner = rule.ownerOf(carried);
                if (rule.ignoresOwn() && owner != null && owner.equals(uuidOf(archetypeChunk, entityIdx))) continue;

                Witnessing.sightedFor(store, commandBuffer, carrier, rule, WitnessSource.PRESENCE, owner);
            }
        }

        @Nullable
        private static UUID uuidOf(@Nonnull ArchetypeChunk<EntityStore> archetypeChunk, int entityIdx)
        {
            UUIDComponent uuid = archetypeChunk.getComponent(entityIdx, UUIDComponent.getComponentType());
            return uuid != null ? uuid.getUuid() : null;
        }
    }

    // ======================== DEATH ========================
    /**
     * Wipes in-flight studies on death for rules with {@code WitnessRule.clearOnDeath}. Used instead
     * of {@link MarkerLifetime#CLEAR_ON_DEATH}, which would remove the earned completions too.
     */
    public static class Death extends DeathSystems.OnDeathSystem
    {
        @Nonnull
        private final Query<EntityStore> query = Archetype.of(AbilityWitness.getComponentType());

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return this.query;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death,
                                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            AbilityWitness witness = store.getComponent(ref, AbilityWitness.getComponentType());
            if (witness == null) return;

            witness.clearOnDeath();
        }
    }
}
