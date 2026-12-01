package me.antir.abilityframework.builtin.ability3;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.system.ISystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.combat.block.GuardSystem;
import me.antir.abilityframework.builtin.ability3.combat.clash.MeleeClashSystem;
import me.antir.abilityframework.builtin.ability3.core.dispatch.InputArmSystem;
import me.antir.abilityframework.builtin.ability3.core.dispatch.MovementStateSystem;
import me.antir.abilityframework.builtin.ability3.core.slots.SlotSubsystem;
import me.antir.abilityframework.builtin.ability3.integration.forge.HammerBuffSystem;
import me.antir.abilityframework.builtin.ability3.integration.triggervolumes.VolumeSystems;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilityIntentSystem;
import me.antir.abilityframework.builtin.ability3.systems.*;
import me.antir.abilityframework.builtin.ability3.systems.combat.CombatContributionSystem;
import me.antir.abilityframework.builtin.ability3.systems.combat.ExperienceSystems;
import me.antir.abilityframework.systems.FoldDamageModifiersSystem;
import me.antir.abilityframework.systems.ItemDamageMetadataSystem;
import me.antir.abilityframework.builtin.ability3.systems.combat.NpcCombatTextSystem;
import me.antir.abilityframework.builtin.ability3.systems.construct.ConstructHitSystem;
import me.antir.abilityframework.builtin.ability3.systems.construct.ConstructSignalSystem;
import me.antir.abilityframework.builtin.ability3.systems.construct.ReservoirSystem;
import me.antir.abilityframework.builtin.ability3.systems.construct.SequencerSystem;
import me.antir.abilityframework.builtin.ability3.systems.construct.behavior.*;
import me.antir.abilityframework.builtin.ability3.systems.construct.projectile.AbilityProjectileSystem;
import me.antir.abilityframework.builtin.ability3.systems.construct.projectile.ProjectileActionDrainSystem;
import me.antir.abilityframework.builtin.ability3.systems.construct.projectile.ProjectileAttachmentSystem;
import me.antir.abilityframework.builtin.ability3.systems.construct.projectile.ProjectileChunkPrepSystem;
import me.antir.abilityframework.builtin.ability3.systems.construct.projectile.ProjectileClashSystem;
import me.antir.abilityframework.builtin.ability3.systems.core.NpcCasterSystem;
import me.antir.abilityframework.builtin.ability3.systems.core.QueuedPressSystem;
import me.antir.abilityframework.builtin.ability3.systems.core.SlotSyncSystem;
import me.antir.abilityframework.builtin.ability3.world.cluster.BlockClusterSystem;
import me.antir.abilityframework.builtin.ability3.world.cluster.ClusterBlockEvents;

/**
 * Every system the module registers, grouped by domain.
 *
 * <p><b>Registration order is load-bearing and this file is where it lives.</b> The engine
 * validates a {@code SystemDependency}'s target at registration time, so a system declaring
 * BEFORE/AFTER another must be registered after it; behavior systems must follow
 * {@code BehaviorStages.init}. Every such constraint is commented at its call site — move a line
 * and you break a rule that compiles fine.
 *
 * <p>Package-private plumbing for {@link AbilitiesModule}.
 */
final class SystemRegistrar
{
    private SystemRegistrar() {}

    static void register(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        registerCore(entityRegistry);
        registerTriggers(entityRegistry);
        registerUnlocks(entityRegistry);
        registerScheduler(entityRegistry);
        registerConstructs(entityRegistry);
        registerCombat(entityRegistry);
        registerSummons(entityRegistry);
    }

    // ======================== CORE CAST / RUNNER / INPUT ========================
    private static void registerCore(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new AbilitySystems.RequestSystem());
        entityRegistry.registerSystem(new AbilitySystems.HoldSystem());
        entityRegistry.registerSystem(new AbilitySystems.SlotTapSystem());
        entityRegistry.registerSystem(new RunnerSystems.TickSystem());
        entityRegistry.registerSystem(new RunnerSystems.CastTickSystem());
        entityRegistry.registerSystem(new RunnerSystems.StopSystem());
        entityRegistry.registerSystem(new RunnerSystems.CastStopSystem());
        entityRegistry.registerSystem(new RunnerSystems.SweepSystem());
        entityRegistry.registerSystem(new RunnerSystems.CastSweepSystem());
        entityRegistry.registerSystem(new RunnerSystems.RestoreSystem());
        entityRegistry.registerSystem(new ThrownMotionSystem());
        entityRegistry.registerSystem(new GripWatchdogSystem());
        entityRegistry.registerSystem(new PullHoldSystem());
        entityRegistry.registerSystem(new WaterWalkSystem());
        // Held-item ability-loadout subsystem (SlotHeldState + held-item watcher). The concrete bar layout
        // is content-registered against SlotLayoutRegistry by the depending plugin.
        SlotSubsystem.register(entityRegistry);
        // Movement-state doors (OnMovementState): the edge detector that turns sprint/sneak/airborne
        // transitions into activations — tap-to-dodge and friends.
        entityRegistry.registerSystem(new MovementStateSystem());
        // Input-binding latch (InputArm): the same "don't read an already-active state as a fresh
        // edge" guarantee MovementStateSystem gives doors, one level up for the keys themselves.
        entityRegistry.registerSystem(new InputArmSystem());
        entityRegistry.registerSystem(new BlockClusterSystem());
        entityRegistry.registerSystem(new ClusterBlockEvents.PlaceSystem());
        entityRegistry.registerSystem(new ClusterBlockEvents.BreakSystem());
        entityRegistry.registerSystem(new QueuedPressSystem());
        entityRegistry.registerSystem(new SlotSyncSystem());
        entityRegistry.registerSystem(new AbilityHolderSystem());
        entityRegistry.registerSystem(new RunnerSystems.InterruptSystem());
        entityRegistry.registerSystem(new RunnerSystems.CastInterruptSystem());
        // Forge-integration bridge (ability → forge direction): re-stamps hammers on Blacksmithing level-ups.
        entityRegistry.registerSystem(new HammerBuffSystem());
    }

    // ======================== TRIGGERS ========================
    private static void registerTriggers(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new TriggerSystems.OnDamageDealt());
        entityRegistry.registerSystem(new TriggerSystems.OnDamageTaken());
        entityRegistry.registerSystem(new TriggerSystems.OnKill());
        entityRegistry.registerSystem(new TriggerSystems.OnDeath());
        entityRegistry.registerSystem(new TriggerSystems.StatThreshold());
        entityRegistry.registerSystem(new TriggerSystems.AttributeThreshold());
        entityRegistry.registerSystem(new TriggerSystems.AttributeChanged());
        entityRegistry.registerSystem(new TriggerSystems.LevelUp());
        entityRegistry.registerSystem(new TriggerSystems.Signal());
        entityRegistry.registerSystem(new TriggerSystems.OnCastOther());
        entityRegistry.registerSystem(new AbilitySystems.IntervalTriggerSystem());
        // Trigger-volume bridge halves (the volume effects only hold a Store; these own the CommandBuffer).
        entityRegistry.registerSystem(new VolumeSystems.RunSystem());
        entityRegistry.registerSystem(new VolumeSystems.ZoneTriggerSystem());
    }

    // ======================== UNLOCKS ========================
    private static void registerUnlocks(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new AbilitySystems.UnlockSystem());
        entityRegistry.registerSystem(new AbilitySystems.UnlockSystem.LevelUpListener());
    }

    // ======================== SCHEDULER / NPC CASTING ========================
    private static void registerScheduler(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new AbilitySystems.SchedulerSystem());
        entityRegistry.registerSystem(new AbilitySystems.SchedulerSystem.PollSystem());
        entityRegistry.registerSystem(new NpcCasterSystem());
        entityRegistry.registerSystem(new NpcAbilityIntentSystem());
    }

    // ======================== CONSTRUCTS / BEHAVIORS / PROJECTILES ========================
    private static void registerConstructs(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new ConstructSystems.BuilderSystem());
        entityRegistry.registerSystem(new ConstructSystems.CascadeSystem());

        // Ticked behaviors: one system per type (archetype-queried), placed by the behavior's Stage.
        // The stage groups must exist before the systems that join them, and the chain anchors order
        // the groups Steer → Motion → PostMotion → Effect.
        BehaviorStages.init(entityRegistry);

        for (ISystem<EntityStore> anchor : BehaviorStages.chain())
            entityRegistry.registerSystem(anchor);

        entityRegistry.registerSystem(new BehaviorSystems.Homing());
        entityRegistry.registerSystem(new BehaviorSystems.Controlled());
        entityRegistry.registerSystem(new BehaviorSystems.FollowOwner());
        entityRegistry.registerSystem(new BehaviorSystems.Orbit());
        entityRegistry.registerSystem(new BehaviorSystems.FollowLook());
        entityRegistry.registerSystem(new BehaviorSystems.FreezeWhenSeen());
        entityRegistry.registerSystem(new BehaviorSystems.Tether());
        // Sticky Pin sessions ride the PostMotion group: captives are placed AFTER the holder moved.
        entityRegistry.registerSystem(new PinFollowSystem());
        entityRegistry.registerSystem(new ReservoirSystem());
        entityRegistry.registerSystem(new SequencerSystem());
        entityRegistry.registerSystem(new AreaSystem());
        // Immediately after the area system: drains parallel-mode staged construct actions
        // in the same spot of the tick where sequential mode runs them inline.
        entityRegistry.registerSystem(new ConstructSystems.ActionDrainSystem());
        entityRegistry.registerSystem(new ConstructSystems.ActionDrainSystem.DrainEventSystem());
        entityRegistry.registerSystem(new BlockStructureSystem());
        entityRegistry.registerSystem(new ConstructHitSystem());
        entityRegistry.registerSystem(new ConstructSignalSystem());
        // Immediately before the projectile system: snapshots reachable chunks on the
        // world thread so the parallel block sweep never touches the chunk store.
        entityRegistry.registerSystem(new ProjectileChunkPrepSystem());
        entityRegistry.registerSystem(new AbilityProjectileSystem());
        // Beam clash: pairs opposing clash projectiles after motion (PostMotion group).
        entityRegistry.registerSystem(new ProjectileClashSystem());
        entityRegistry.registerSystem(new ProjectileAttachmentSystem());
        // Immediately after the projectile system: drains parallel-mode staged actions
        // in the same spot of the tick where sequential mode runs them inline.
        entityRegistry.registerSystem(new ProjectileActionDrainSystem());
        entityRegistry.registerSystem(new ProjectileActionDrainSystem.DrainEventSystem());
    }

    // ======================== DAMAGE / XP / GUARD / CLASH ========================
    private static void registerCombat(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        // FoldDamageModifiersSystem and ItemDamageMetadataSystem used to register here and now
        // register on the PARENT plugin: everything that orders against them (JJH's dozen, the guard
        // and the clash below) would fail to register at all if this sub-plugin were switched off,
        // and SystemDependency.validate throws rather than skipping the edge.
        entityRegistry.registerSystem(new NpcCombatTextSystem());
        // Declarative XP sources (Leveling.Experience): one tap per earning moment — cast,
        // attributed damage/kill (AFTER Fold, BEFORE ApplyDamage), damage taken, and native
        // construct hits/kills credited through the owner. All opt-in per ability.
        entityRegistry.registerSystem(new ExperienceSystems.FromCast());
        entityRegistry.registerSystem(new ExperienceSystems.FromLevelUp());
        entityRegistry.registerSystem(new ExperienceSystems.FromDealtDamage());
        entityRegistry.registerSystem(new ExperienceSystems.FromKill());
        entityRegistry.registerSystem(new ExperienceSystems.FromDamageTaken());
        entityRegistry.registerSystem(new ExperienceSystems.FromConstructDamage());
        entityRegistry.registerSystem(new ExperienceSystems.FromConstructKill());
        // Combat participation: record eligible attackers into the per-victim ledger (AFTER Fold),
        // and auto-mark player summons as eligible.
        entityRegistry.registerSystem(new CombatContributionSystem());
        // SureHitSystems.MarkerSystem / ClearMarker register in ArcaneContent.bootstrap and query the
        // DamageAmpMark component type registered above.
        // Guard/parry mitigation. Declares AFTER ItemDamageMetadataSystem and BEFORE
        // FoldDamageModifiersSystem — both parent-registered, so both are already there.
        entityRegistry.registerSystem(new GuardSystem());
        // Melee clash resolution. Declares BEFORE GuardSystem (a mid-swing defender is striking,
        // not guarding) — the engine validates targets at registration, so this registers after it.
        entityRegistry.registerSystem(new MeleeClashSystem());
    }

    // ======================== SUMMONS ========================
    private static void registerSummons(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new SummonPolicySystems.OwnerDeathSystem());
        entityRegistry.registerSystem(new SummonPolicySystems.OwnerGoneSystem());
        entityRegistry.registerSystem(new SummonPolicySystems.SummonLeashSystem());
        entityRegistry.registerSystem(new SummonTamingSystems.KillTamingSystem());
        entityRegistry.registerSystem(new SummonTamingSystems.DamageGuardSystem());
        entityRegistry.registerSystem(new SummonTamingSystems.DefendOwnerSystem());
        entityRegistry.registerSystem(new SummonSystems.CommandSystem());
        // Per-query owner/sibling (later: faction) attitude lens on the NPC AttitudeView —
        // replaces the expiring overrideAttitude that used to flip tamed pets hostile.
        entityRegistry.registerSystem(new SummonSystems.AttitudeSystem());
        entityRegistry.registerSystem(new SummonSystems.CombatExpContributer());
    }
}
