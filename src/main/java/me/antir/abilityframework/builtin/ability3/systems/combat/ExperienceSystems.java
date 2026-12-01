package me.antir.abilityframework.builtin.ability3.systems.combat;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.dependency.SystemGroupDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.systems.FoldDamageModifiersSystem;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.TameData;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import me.antir.abilityframework.builtin.ability3.core.action.combat.DealDamageAction;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.damage.AbilitySource;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityLevelUpEvent;
import me.antir.abilityframework.builtin.ability3.util.AbilityProgression;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeService;
import me.antir.abilityframework.builtin.archetype.data.IArchetype;

import javax.annotation.Nonnull;
import java.util.Set;

/**
 * The declarative XP taps behind {@code Leveling.Experience} (see {@code XpSourceDef}):
 * one thin system per earning moment, exactly like {@code TriggerSystems} is one thin
 * system per activation door. Each system watches its signal, fast-rejects through the
 * entity-wide {@code AbilityBooks.xpSourceMask} (one AND, the same shape as the
 * passive trigger mask), resolves the earning slot/program, and grants through the ONE
 * funnel ({@link AbilityProgression}) — so AbilityExperienceEvent/AbilityLevelUpEvent
 * hold for declarative sources exactly as for actions, commands, and the plugin API.
 *
 * <p><b>Attribution rules:</b> ability-attributed damage ({@link AbilitySource}) feeds
 * the {@code DealtDamage}/{@code Kill} kinds at the SNAPSHOT level it was cast with; a
 * construct's native hits (its own melee, no AbilitySource) feed the {@code Construct*}
 * kinds through its {@link Construct} provenance — mutually exclusive by construction,
 * so declaring both never double-counts one hit. Trigger-chained hits
 * ({@link DealDamageAction#TRIGGER_DAMAGE}) never grant, mirroring the trigger doors.
 *
 * <p><b>Ordering:</b> the damage systems run AFTER {@link FoldDamageModifiersSystem}
 * (finalized amount) and BEFORE {@link DamageSystems.ApplyDamage} (once per hit, fatal
 * hit included), the same bracket as {@link CombatContributionSystem}.
 */
public final class ExperienceSystems
{
    @Nonnull
    private static final ComponentType<EntityStore, AbilitySlots> ABILITY_SLOTS_COMPONENT_TYPE = AbilitySlots.getComponentType();

    private ExperienceSystems() {}

    /** The shared damage-pipeline bracket (built lazily — DamageModule.get() is unsafe in static init). */
    private static Set<Dependency<EntityStore>> damageDependencies()
    {
        return Set.of(
                new SystemGroupDependency<>(Order.AFTER, DamageModule.get().getGatherDamageGroup()),
                new SystemGroupDependency<>(Order.AFTER, DamageModule.get().getFilterDamageGroup()),
                new SystemDependency<>(Order.AFTER, FoldDamageModifiersSystem.class),
                new SystemDependency<>(Order.BEFORE, DamageSystems.ApplyDamage.class));
    }

    /** A real hit that is NOT a passive-trigger cascade's DealDamage (which would multiply XP). */
    private static boolean isRealHit(@Nonnull Damage damage)
    {
        return !damage.isCancelled() && damage.getAmount() > 0.0f
                && !Boolean.TRUE.equals(damage.getIfPresentMetaObject(DealDamageAction.TRIGGER_DAMAGE));
    }

    /**
     * Applies every source of {@code kind} for one earning moment, each down its own
     * routing: ability XP by default (summed, ONE AbilityProgression grant), the owner's
     * {@link TameData} companion XP for {@code "To": "Companion"}, or archetype MASTERY
     * XP for {@code "Archetype"}-routed sources ({@link ArchetypeService#addXp} no-ops
     * unless the owner holds a masterable archetype of that id).
     *
     * <p>{@code units} is what the Amount multiplies: finalized damage for the damage
     * kinds (a {@code PerHit} source flattens it back to 1), levels gained for LevelUp,
     * 1 for the flat kinds. {@code companionAbilityId} keys Companion banking (the
     * construct's spawning ability); null outside the construct kinds.
     */
    private static void grant(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner,
                              String abilityId, AbilityProgram program, int kind, int level,
                              float units, String companionAbilityId)
    {
        int abilityXp = 0;
        int companionXp = 0;
        for (AbilityProgram.XpSource source : program.xpSources)
        {
            if (source.kind != kind) continue;
            int xp = Math.round(source.amount.get(level) * (source.perHit ? 1.0f : units));
            if (xp <= 0) continue;
            if (!source.archetypeId.isEmpty())
            {
                IArchetype archetype = ArchetypeService.get(source.archetypeId);
                if (archetype != null) ArchetypeService.addXp(archetype, xp, owner, store, commandBuffer);
            }
            else if (source.toCompanion) companionXp += xp;
            else abilityXp += xp;
        }
        if (abilityXp > 0) AbilityProgression.grantExperience(store, commandBuffer, owner, abilityId, abilityXp);
        if (companionXp > 0 && companionAbilityId != null)
        {
            AbilityData data = PendingComponents.ensure(store, commandBuffer, owner, AbilityData.getComponentType());
            data.ensureExtension(companionAbilityId, TameData.class).xp += companionXp;
        }
    }

    /**
     * The whole grant path for one AbilitySource-attributed hit/kill: resolve the caster's
     * slot, gate by the masks, and grant at the source's cast-time snapshot level.
     */
    private static void grantAttributed(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                        Ref<EntityStore> victim, AbilitySource source, int kind, float scale)
    {
        Ref<EntityStore> caster = source.getCaster();
        if (caster == null || !caster.isValid()) return;
        if (caster.getIndex() == victim.getIndex()) return; // no XP from hurting yourself (anti-farm)
        int generation = AbilityDefinitions.generation();
        if ((AbilityBooks.xpSourceMask(store, caster, generation) & kind) == 0) return;
        int slot = AbilityBooks.slotOf(store, caster, source.getAbilityId());
        if (slot < 0) return;
        AbilityProgram program = AbilityBooks.program(store, caster, slot, generation);
        if (program == null || (program.xpSourceMask & kind) == 0) return;

        grant(store, commandBuffer, caster, source.getAbilityId(), program, kind, source.getAbilityLevel(), scale, null);
    }

    /**
     * The whole grant path for one native construct hit/kill: read the construct's
     * provenance, resolve the OWNER's slot for the spawning ability, and grant at the
     * spawn-time snapshot level. Construct experience lives on the caster — the ability-XP
     * side by default, or the owner's {@link TameData} companion XP for sources routed
     * {@code "To": "Companion"} (the summon's own progression, one source of truth on the
     * owner like all taming state).
     */
    private static void grantConstruct(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                       Ref<EntityStore> attacker, Ref<EntityStore> victim, int kind, float scale)
    {
        Construct construct = store.getComponent(attacker, Construct.getComponentType());
        if (construct == null || construct.abilityId.isEmpty()) return;
        Ref<EntityStore> owner = construct.owner(store);
        if (owner == null || !owner.isValid()) return;
        if (owner.getIndex() == victim.getIndex()) return; // a construct hurting its owner earns nothing

        int generation = AbilityDefinitions.generation();
        if ((AbilityBooks.xpSourceMask(store, owner, generation) & kind) == 0) return;
        int slot = AbilityBooks.slotOf(store, owner, construct.abilityId);
        if (slot < 0) return;
        AbilityProgram program = AbilityBooks.program(store, owner, slot, generation);
        if (program == null || (program.xpSourceMask & kind) == 0) return;

        int level = Math.max(1, construct.casterLevelAtSpawn);
        grant(store, commandBuffer, owner, construct.abilityId, program, kind, level, scale, construct.abilityId);
    }

    /**
     * The {@code Cast} tap: a successful MANUAL/HELD activation earns its flat sources.
     * Rides the same {@link AbilityCastEvent} as OnCastOther, so trigger-originated casts
     * never earn — a passive cascade can't farm its own cast XP.
     */
    public static final class FromCast extends EntityEventSystem<EntityStore, AbilityCastEvent>
    {
        public FromCast()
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
            if (!event.succeeded()) return; // a press that failed earned nothing
            AbilityProgram program = event.castProgram();
            if (program == null || (program.xpSourceMask & AbilityProgram.XpSource.CAST) == 0) return;
            Ref<EntityStore> caster = archetypeChunk.getReferenceTo(entityIdx);
            if (!AbilityBooks.knows(store, caster, program.id)) return;
            int level = AbilityBooks.level(store, caster, program.id, program);
            grant(store, commandBuffer, caster, program.id, program, AbilityProgram.XpSource.CAST, level, 1.0f, null);
        }
    }

    /** The {@code DealtDamage} tap: ability-attributed finalized damage, per 1.0 dealt. */
    public static final class FromDealtDamage extends DamageEventSystem
    {
        private Set<Dependency<EntityStore>> dependencies;

        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public Set<Dependency<EntityStore>> getDependencies()
        {
            if (dependencies == null) dependencies = damageDependencies();
            return dependencies;
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (!isRealHit(damage)) return;
            if (!(damage.getSource() instanceof AbilitySource source)) return;
            grantAttributed(store, commandBuffer, archetypeChunk.getReferenceTo(entityIdx), source,
                    AbilityProgram.XpSource.DEALT_DAMAGE, damage.getAmount());
        }
    }

    /**
     * The {@code Kill} tap: a flat grant when this ability lands the killing blow.
     * Authoritative — reads the fatal {@link Damage} off the engine {@link DeathComponent}
     * the instant it's attached, so the credited caster is exactly whoever killed.
     */
    public static final class FromKill extends DeathSystems.OnDeathSystem
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> entity, @Nonnull DeathComponent death, @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Damage info = death.getDeathInfo();
            if (info == null || !(info.getSource() instanceof AbilitySource source)) return;
            grantAttributed(store, commandBuffer, entity, source, AbilityProgram.XpSource.KILL, 1.0f);
        }
    }

    /**
     * The {@code DamageTaken} tap: the learner takes real foreign damage, and EVERY
     * learned ability declaring the kind earns per 1.0 taken — endurance-style leveling,
     * no attribution needed. Environmental damage counts (any real hurt is the signal);
     * self-inflicted damage never does.
     */
    public static final class FromDamageTaken extends DamageEventSystem
    {
        private Set<Dependency<EntityStore>> dependencies;

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public Set<Dependency<EntityStore>> getDependencies()
        {
            if (dependencies == null) dependencies = damageDependencies();
            return dependencies;
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (!isRealHit(damage)) return;
            Ref<EntityStore> victim = archetypeChunk.getReferenceTo(entityIdx);
            int generation = AbilityDefinitions.generation();
            if ((AbilityBooks.xpSourceMask(store, victim, generation) & AbilityProgram.XpSource.DAMAGE_TAKEN) == 0) return;

            if (damage.getSource() instanceof Damage.EntitySource entitySource
                    && entitySource.getRef() != null && entitySource.getRef().getIndex() == victim.getIndex())
                return; // self-inflicted (anti-farm)

            int slotCount = AbilityBooks.slotCount(store, victim);
            for (int slot = 0; slot < slotCount; slot++)
            {
                AbilityProgram program = AbilityBooks.program(store, victim, slot, generation);
                if (program == null || (program.xpSourceMask & AbilityProgram.XpSource.DAMAGE_TAKEN) == 0) continue;
                int level = AbilityBooks.level(store, victim, program.id, program);
                grant(store, commandBuffer, victim, program.id, program, AbilityProgram.XpSource.DAMAGE_TAKEN, level, damage.getAmount(), null);
            }
        }
    }

    /**
     * The {@code LevelUp} tap: this ability gaining a level pays its (always
     * archetype-routed, link-enforced) sources once per level gained — how an ability
     * feeds mastery back into its parent archetype. An archetype whose own mastery
     * level-up grants ability XP can bounce back through here; both progressions are
     * capped, so the exchange terminates — but author the two rates with that loop in
     * mind.
     */
    public static final class FromLevelUp extends EntityEventSystem<EntityStore, AbilityLevelUpEvent>
    {
        public FromLevelUp()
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
            int generation = AbilityDefinitions.generation();
            if ((AbilityBooks.xpSourceMask(store, owner, generation) & AbilityProgram.XpSource.LEVEL_UP) == 0) return;
            // Stale-slot defense (mirrors TriggerSystems.LevelUp): only pay while the slot
            // still holds the levelled ability.
            AbilityProgram program = AbilityBooks.program(store, owner, event.slot, generation);
            if (program == null || !program.id.equals(event.abilityId)
                    || (program.xpSourceMask & AbilityProgram.XpSource.LEVEL_UP) == 0) return;

            grant(store, commandBuffer, owner, program.id, program, AbilityProgram.XpSource.LEVEL_UP,
                    Math.min(event.newLevel, program.maxLevel), event.newLevel - event.oldLevel, null);
        }
    }

    /** The {@code ConstructDealtDamage} tap: a construct's NATIVE finalized hit, credited through its owner. */
    public static final class FromConstructDamage extends DamageEventSystem
    {
        private Set<Dependency<EntityStore>> dependencies;

        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public Set<Dependency<EntityStore>> getDependencies()
        {
            if (dependencies == null) dependencies = damageDependencies();
            return dependencies;
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (!isRealHit(damage)) return;
            // AbilitySource hits are the DealtDamage kind (attributed to the caster) — never both.
            if (damage.getSource() instanceof AbilitySource || !(damage.getSource() instanceof Damage.EntitySource source)) return;
            Ref<EntityStore> attacker = source.getRef();
            if (attacker == null || !attacker.isValid()) return;
            grantConstruct(store, commandBuffer, attacker, archetypeChunk.getReferenceTo(entityIdx),
                    AbilityProgram.XpSource.CONSTRUCT_DEALT_DAMAGE, damage.getAmount());
        }
    }

    /** The {@code ConstructKill} tap: a construct's native killing blow, credited through its owner. */
    public static final class FromConstructKill extends DeathSystems.OnDeathSystem
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> entity, @Nonnull DeathComponent death, @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Damage info = death.getDeathInfo();
            if (info == null) return;
            if (info.getSource() instanceof AbilitySource || !(info.getSource() instanceof Damage.EntitySource source)) return;
            Ref<EntityStore> attacker = source.getRef();
            if (attacker == null || !attacker.isValid()) return;
            grantConstruct(store, commandBuffer, attacker, entity, AbilityProgram.XpSource.CONSTRUCT_KILL, 1.0f);
        }
    }
}
