package me.antir.abilityframework.builtin.ability3.systems;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.component.system.ISystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.core.TriggerDispatch;
import me.antir.abilityframework.builtin.ability3.core.action.combat.DealDamageAction;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.triggers.EventTrigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.OnStatThresholdTrigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.TriggerFamily;
import me.antir.abilityframework.builtin.ability3.core.triggers.AttributeChange;
import me.antir.abilityframework.builtin.ability3.core.triggers.OnSignalTrigger;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityLevelUpEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilitySignalEvent;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.clamp.IAttributeBound;
import me.antir.abilityframework.builtin.attributes.data.clamp.RangeBound;
import me.antir.abilityframework.builtin.attributes.api.events.AttributeChangedEvent;

import javax.annotation.Nonnull;
import java.util.Set;

/**
 * The event sources that open trigger DOORS: each system watches one signal (damage
 * dealt/taken, death, a stat crossing, another ability's cast), identifies the OWNER
 * whose abilities may fire and the OTHER party to seed as the target, builds its family's
 * PAYLOAD (the object the family's doors declare they read — a {@link Damage} verbatim, an
 * {@link AttributeChange}, …), and hands off to the single {@link
 * AbilityActivator#fireTrigger} dispatch — which does the book lookup, the passive-mask
 * fast-reject, and the per-slot match/activate. Adding a new trigger source is one more
 * thin system here (plus a {@link TriggerFamily}); the matching + activation logic is
 * never re-copied. A STATEFUL source (per-slot bookkeeping like {@link StatThreshold}'s
 * edge masks) uses {@link TriggerDispatch} directly with its own matcher instead of a
 * hand-rolled slot loop.
 *
 * <p><b>Owner vs. query:</b> ON_DAMAGE_TAKEN / ON_DEATH / ON_STAT_THRESHOLD fire on the
 * entity IN the event, so those systems query {@code Archetype.of(AbilitySlots)}.
 * ON_DEALT_DAMAGE / ON_KILL fire on the OTHER party (the attacker), which is not the
 * event's entity, so those query broadly and let {@code fireTrigger} reject a bookless
 * attacker.
 */
public class TriggerSystems
{
    @Nonnull
    private static final ComponentType<EntityStore, AbilitySlots> ABILITY_SLOTS_COMPONENT_TYPE = AbilitySlots.getComponentType();

    /**
     * Death triggers run BEFORE the native death finalizers so the reacting ability sees
     * the entity intact — health not yet cleared, effects still on, respawn not yet
     * prompted. (These are all {@code OnDeathSystem}s in the same DeathComponent-add pass,
     * so a BEFORE edge orders us ahead of them.)
     */
    @Nonnull
    private static final Set<Dependency<EntityStore>> BEFORE_DEATH_FINALIZERS = Set.of(
            new SystemDependency<>(Order.BEFORE, DeathSystems.ClearHealth.class),
            new SystemDependency<>(Order.BEFORE, DeathSystems.ClearEntityEffects.class),
            new SystemDependency<>(Order.BEFORE, DeathSystems.PlayerDeathScreen.class));

    public interface AbilityTriggerSystem extends ISystem<EntityStore> {}

    /** The attacker's entity source of a damage event, or null (world/environmental damage). */
    private static Ref<EntityStore> attackerOf(@Nonnull Damage damage)
    {
        return damage.getSource() instanceof Damage.EntitySource entitySource ? entitySource.getRef() : null;
    }

    /** A real damage event that is NOT one of our own ability's DealDamage (which would loop). */
    private static boolean isForeignDamage(@Nonnull Damage damage)
    {
        return !damage.isCancelled() && damage.getAmount() > 0.0f
                && !Boolean.TRUE.equals(damage.getMetaObject(DealDamageAction.TRIGGER_DAMAGE));
    }

    public static final class OnDamageDealt extends DamageEventSystem implements AbilityTriggerSystem
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (!isForeignDamage(damage)) return;
            Ref<EntityStore> victim = archetypeChunk.getReferenceTo(entityIdx);
            AbilityActivator.fireTrigger(store, commandBuffer, attackerOf(damage), TriggerFamily.ON_DEALT_DAMAGE,
                    damage, victim, null);
        }
    }

    public static final class OnDamageTaken extends DamageEventSystem implements AbilityTriggerSystem
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (!isForeignDamage(damage)) return;
            Ref<EntityStore> victim = archetypeChunk.getReferenceTo(entityIdx);
            AbilityActivator.fireTrigger(store, commandBuffer, victim, TriggerFamily.ON_DAMAGE_TAKEN,
                    damage, attackerOf(damage), null);
        }
    }

    public static final class OnDeath extends DeathSystems.OnDeathSystem implements AbilityTriggerSystem
    {
        @Nonnull
        public Set<Dependency<EntityStore>> getDependencies() {
            return BEFORE_DEATH_FINALIZERS;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> entity, @Nonnull DeathComponent death, @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Damage damage = death.getDeathInfo();
            if (damage == null) return;
            // The dying entity itself owns ON_DEATH — fires for EVERY death (fall, drowning,
            // void, a kill), attacker or not; the attacker (if any) is only the seed target.
            AbilityActivator.fireTrigger(store, commandBuffer, entity, TriggerFamily.ON_DEATH,
                    damage, attackerOf(damage), null);
        }

        @Nonnull
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }
    }

    public static final class OnKill extends DeathSystems.OnDeathSystem implements AbilityTriggerSystem
    {
        @Nonnull
        public Set<Dependency<EntityStore>> getDependencies() {
            return BEFORE_DEATH_FINALIZERS;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> entity, @Nonnull DeathComponent death, @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Damage damage = death.getDeathInfo();
            if (damage == null) return;
            // The victim (entity) seeds the killer's trigger; a bookless/absent killer is
            // rejected inside fireTrigger (environmental deaths have no EntitySource).
            AbilityActivator.fireTrigger(store, commandBuffer, attackerOf(damage), TriggerFamily.ON_KILL,
                    damage, entity, null);
        }

        @Nonnull
        public Query<EntityStore> getQuery() {
            return Query.any();
        }
    }

    /**
     * The OnStatThreshold door: polls each entity's watched stats once per tick and fires
     * on the EDGE — the tick a threshold flips from unmet to met — re-arming only once the
     * stat recovers past the line. The crossing state is a per-slot bitmask on the
     * AbilityCooldowns (bit i = the slot's i-th event-trigger SITE met last poll), seeded to
     * "assume met" so a below-threshold spawn/relog never fires. The slot/site walk is
     * {@link TriggerDispatch}; only the edge bookkeeping lives here, as a stateful
     * {@link TriggerDispatch.TriggerMatcher} — the pattern for any polled/stateful source.
     */
    public static final class StatThreshold extends EntityTickingSystem<EntityStore> implements AbilityTriggerSystem
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            if ((AbilityBooks.passiveTriggerMask(store, owner, AbilityDefinitions.generation())
                & TriggerFamily.ON_STAT_THRESHOLD.bit()) == 0) return;
            EntityStatMap stats = archetypeChunk.getComponent(entityIdx, EntityStatMap.getComponentType());
            if (stats == null) return;
            TriggerDispatch.dispatch(store, commandBuffer, owner, TriggerFamily.ON_STAT_THRESHOLD.bit(),
                new EdgeMatcher(stats, commandBuffer), null, null, TriggerDispatch.ALL_SLOTS);
        }

        /** Per-slot edge bookkeeping: reads the mask in beginSlot, matches crossings, writes it back in endSlot. */
        private static final class EdgeMatcher implements TriggerDispatch.TriggerMatcher
        {
            private final EntityStatMap stats;
            private final CommandBuffer<EntityStore> commandBuffer;
            private int edge;
            private int newEdge;

            EdgeMatcher(EntityStatMap stats, CommandBuffer<EntityStore> commandBuffer)
            {
                this.stats = stats;
                this.commandBuffer = commandBuffer;
            }

            @Override
            public void beginSlot(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                  String abilityId, AbilityProgram program, int level)
            {
                edge = AbilityBooks.statEdgeMask(access, ref, abilityId);
                newEdge = edge;
            }

            @Override
            public boolean matches(EventTrigger<?> trigger, int level, int siteBit, AbilityProgram.Move move)
            {
                if (siteBit >= 32) return false;   // the edge mask holds 32 sites
                // Bit ownership guarantees the type: dispatch only routes ON_STAT_THRESHOLD here.
                OnStatThresholdTrigger threshold = (OnStatThresholdTrigger) trigger;
                EntityStatValue value = stats.get(threshold.statIndex());
                if (value == null) return false;
                boolean met = threshold.meets(level, value.get(), value.getMax());
                int bit = 1 << siteBit;
                boolean crossed = met && (edge & bit) == 0; // unmet -> met crossing
                if (met) newEdge |= bit; else newEdge &= ~bit;
                return crossed;
            }

            @Override
            public void endSlot(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
            {
                // Writes go through the tick's own CommandBuffer, captured at construction: the
                // accessor dispatch hands down is a read Store, and writing the edge mask may have
                // to ATTACH the cooldown component, which a Store cannot do inside a tick.
                if (newEdge != edge) AbilityBooks.setStatEdgeMask(commandBuffer, ref, abilityId, newEdge);
            }
        }
    }

    /**
     * The OnAttributeThreshold door: the AntirAttributes mirror of {@link StatThreshold},
     * but event-driven instead of polled. AntirAttributes already fires an {@link
     * AttributeChangedEvent} (old→new) whenever an effective value changes, so the crossing
     * is read straight off the event — no per-tick poll, no per-slot edge state, and an
     * attribute that merely SPAWNS below a line (no change event) never mis-fires. Percent
     * thresholds read the attribute's RangeBound max; unbounded attributes have no max, so a
     * Percent trigger on them stays inert.
     */
    public static final class AttributeThreshold extends EntityEventSystem<EntityStore, AttributeChangedEvent> implements AbilityTriggerSystem
    {
        public AttributeThreshold()
        {
            super(AttributeChangedEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AttributeChangedEvent event)
        {
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            if ((AbilityBooks.passiveTriggerMask(store, owner, AbilityDefinitions.generation())
                & TriggerFamily.ON_ATTRIBUTE_THRESHOLD.bit()) == 0) return;
            // The bound max depends only on the changed attribute — resolve it once per event.
            double max = boundMax(archetypeChunk.getComponent(entityIdx, EntityAttributeMap.getComponentType()), event.typeIndex);
            AbilityActivator.fireTrigger(store, commandBuffer, owner, TriggerFamily.ON_ATTRIBUTE_THRESHOLD,
                    new AttributeChange(event.typeIndex, event.oldValue, event.newValue, max),
                    null, null);
        }

        /** The attribute's effective max for percent thresholds (a RangeBound), or 0 if unbounded. */
        private static double boundMax(EntityAttributeMap attrs, int typeIndex)
        {
            if (attrs == null) return 0.0;
            IAttributeBound bound = attrs.getBound(typeIndex);
            return bound instanceof RangeBound range ? range.getMax() : 0.0;
        }
    }

    /**
     * The OnAttributeChanged door: the plain-change sibling of {@link AttributeThreshold} —
     * every {@link AttributeChangedEvent} on a watched attribute fires, no crossing test.
     * Event-driven, so entities whose attributes are quiet pay nothing.
     */
    public static final class AttributeChanged extends EntityEventSystem<EntityStore, AttributeChangedEvent> implements AbilityTriggerSystem
    {
        public AttributeChanged()
        {
            super(AttributeChangedEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AttributeChangedEvent event)
        {
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            AbilityActivator.fireTrigger(store, commandBuffer, owner, TriggerFamily.ON_ATTRIBUTE_CHANGED,
                    new AttributeChange(event.typeIndex, event.oldValue, event.newValue, 0.0),
                    null, null);
        }
    }

    /**
     * The OnSignal door: consumes an {@link AbilitySignalEvent} invoked on a recipient (by
     * the FireSignal action) and fires the recipient's matching OnSignal triggers. Before
     * dispatch, the signal's numeric data is written into the recipient's {@link
     * AbilityData} numbers (verbatim key spellings) so the reacting ability's actions read
     * it like any blackboard value; the emitter seeds the target buffer and the emitting
     * ability is skipped (no self-loop).
     */
    public static final class Signal extends EntityEventSystem<EntityStore, AbilitySignalEvent> implements AbilityTriggerSystem
    {
        public Signal()
        {
            super(AbilitySignalEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AbilitySignalEvent event)
        {
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            if ((AbilityBooks.passiveTriggerMask(store, owner, AbilityDefinitions.generation())
                & TriggerFamily.ON_SIGNAL.bit()) == 0) return;

            if (!event.data.isEmpty())
            {
                AbilityData data = archetypeChunk.getComponent(entityIdx, AbilityData.getComponentType());
                if (data != null)
                {
                    for (var entry : event.data.entrySet())
                        data.setNumber(DataKeys.intern(entry.getKey()), entry.getValue());
                }
            }

            AbilityActivator.fireTrigger(store, commandBuffer, owner, TriggerFamily.ON_SIGNAL,
                    new OnSignalTrigger.Signal(event.id, event.data),
                    event.source, event.sourceAbilityId);
        }
    }

    /**
     * The OnLevelUp door: consumes {@link AbilityLevelUpEvent} (fired on the owner after
     * the book is updated) and fires the LEVELLED ability's own OnLevelUp triggers — the
     * event names the slot, so no scan; other abilities never react.
     */
    public static final class LevelUp extends EntityEventSystem<EntityStore, AbilityLevelUpEvent> implements AbilityTriggerSystem
    {
        public LevelUp()
        {
            super(AbilityLevelUpEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AbilityLevelUpEvent event)
        {
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            // Stale-slot defense: the event names the slot; only fire when it still holds
            // the levelled ability. The slot filter keeps other abilities from reacting.
            AbilityProgram program = AbilityBooks.program(store, owner, event.slot, AbilityDefinitions.generation());
            if (program == null || !program.id.equals(event.abilityId)) return;

            TriggerDispatch.dispatch(store, commandBuffer, owner, TriggerFamily.ON_LEVEL_UP,
                    null, null, null, event.slot);
        }
    }

    /**
     * The OnCastOther door as an event system: consumes the {@link AbilityCastEvent} that
     * a successful non-trigger cast announces and dispatches every OTHER learned ability
     * whose OnCastOther matches (the just-cast ability is skipped, so it never triggers
     * itself). Trigger casts don't announce, so chains cannot form.
     */
    public static final class OnCastOther extends EntityEventSystem<EntityStore, AbilityCastEvent> implements AbilityTriggerSystem
    {
        public OnCastOther()
        {
            super(AbilityCastEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AbilityCastEvent event)
        {
            // A FAILED press is not a cast and must never become a trigger. The event carries both
            // outcomes since step 8, and this is the one place authored OnCastOther doors are
            // dispatched -- so filtering here means no author can forget it.
            if (!event.succeeded()) return;
            AbilityProgram castProgram = event.castProgram();
            if (castProgram == null) return;
            Ref<EntityStore> caster = archetypeChunk.getReferenceTo(entityIdx);
            AbilityActivator.fireTrigger(store, commandBuffer, caster, TriggerFamily.ON_CAST_OTHER,
                    castProgram, null, castProgram.id);
        }
    }
}
