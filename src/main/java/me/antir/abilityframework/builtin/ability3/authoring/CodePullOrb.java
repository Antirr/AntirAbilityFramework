package me.antir.abilityframework.builtin.ability3.authoring;

import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;
import me.antir.abilityframework.builtin.ability3.core.action.state.CostAction;
import me.antir.abilityframework.builtin.ability3.core.action.control.ForEachTargetAction;
import me.antir.abilityframework.builtin.ability3.core.action.control.IfAction;
import me.antir.abilityframework.builtin.ability3.core.action.spawn.LaunchConstructAction;
import me.antir.abilityframework.builtin.ability3.core.action.spawn.MoveConstructAction;
import me.antir.abilityframework.builtin.ability3.core.action.ui.NotifyAction;
import me.antir.abilityframework.builtin.ability3.core.action.fx.PlayAnimationAction;
import me.antir.abilityframework.builtin.ability3.core.action.fx.PlaySoundAction;
import me.antir.abilityframework.builtin.ability3.core.action.state.CaptureRefAction;
import me.antir.abilityframework.builtin.ability3.core.action.state.ConsumeRefAction;
import me.antir.abilityframework.builtin.ability3.core.action.spawn.StopProjectileAction;
import me.antir.abilityframework.builtin.ability3.core.action.state.FlagAction;
import me.antir.abilityframework.builtin.ability3.core.action.state.SetMoveSlotAction;
import me.antir.abilityframework.builtin.ability3.core.action.spawn.SpawnConstructAction;
import me.antir.abilityframework.builtin.ability3.core.action.fx.SpawnModelParticleAction;
import me.antir.abilityframework.builtin.ability3.core.action.fx.SpawnParticleAction;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructFilter;
import me.antir.abilityframework.builtin.ability3.core.action.state.HasFlagAction;
import me.antir.abilityframework.builtin.ability3.core.action.guard.QueryGuard;
import me.antir.abilityframework.builtin.ability3.core.query.RayQuery;
import me.antir.abilityframework.builtin.ability3.core.query.SelfQuery;
import me.antir.abilityframework.builtin.ability3.core.query.SphereQuery;
import me.antir.abilityframework.builtin.ability3.core.unlock.requirement.AbilityLevelRequirement;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability3.data.cost.StatCost;

/**
 * PROOF — ARCANE Pull Orb authored ENTIRELY in code (pure object graph, no JSON), registered under a
 * distinct id ({@code code_pull_orb}) so {@code arcane_pull_orb.json} keeps its name and both
 * coexist. Line-for-line the same six moves: Warp / Summon / Attune / Grab / Release / Launch.
 *
 * <p>Action-only gate model: each move's checks are its LEADING guard/IAbilityCost actions (the technique
 * template's {@code Flag DomainAmplification Present:false} gate is prepended to every move via
 * {@link #techniqueGate}); crouch steering is a dispatch {@code Variants} bit, not a guard.
 * Per-level values that JSON writes as arrays (GroupCap, PierceBlocks) use
 * {@link ScaledFloat#perLevel}; expression amounts use {@link ScaledFloat#ofExpression}.
 */
public final class CodePullOrb extends AbilityAsset
{
    public CodePullOrb()
    {
        super("code_pull_orb");
        withMaxLevel(10);
        addTag("Ability").addChild("ARCANE").addChild("Technique").addChild("Blue");
    }

    /** Inlined from the parent technique template: no technique while Domain Amplification is up. */
    private static Action techniqueGate()
    {
        return new HasFlagAction("DomainAmplification").present(false);
    }

    /** Sphere over the caster's own blue orbs. */
    private static SphereQuery blueOrbs()
    {
        return new SphereQuery(ScaledFloat.of(48.0f), false)
            .filter(new ConstructFilter().ownedByCaster(true).group("arcane_blue"));
    }

    @Override
    protected void defineMoves()
    {
        // ---- Warp (Primary, crouch variant): recall every blue orb to your aim ------------------
        addMove("Warp", move("Primary")
            .variants("Sneaking")
            .cooldown(3.0f)
            .unlock(new AbilityLevelRequirement("code_pull_orb", 4))
            .execute(
                techniqueGate(),
                new QueryGuard(blueOrbs()),
                new CostAction(new StatCost("CursedEnergy", ScaledFloat.of(30f)).modifier("ArcaneCost"), true),
                new PlaySoundAction("SFX_Portal_Neutral_Open", Anchor.Caster),
                new ForEachTargetAction(blueOrbs(),
                    new MoveConstructAction(14.0f, 1.0f),
                    new SpawnParticleAction("VoidImpact").target(Anchor.Targets).scale(0.8f),
                    new NotifyAction("Warped Blue"))));

        // ---- Summon (Primary): drop a blue orb, capped per level --------------------------------
        addMove("Summon", move("Primary")
            .cooldown(14.0f)
            .execute(
                techniqueGate(),
                new CostAction(new StatCost("CursedEnergy", ScaledFloat.ofExpression("250 - 15 * level")).modifier("ArcaneCost"), true),
                new PlayAnimationAction("Interact").sendToSelf(true),
                new PlaySoundAction("SFX_Portal_Neutral_Open", Anchor.Caster),
                new SpawnConstructAction()
                    .construct("arcane_blue_orb")
                    .group("arcane_blue")
                    .groupCap(ScaledFloat.perLevel(1, 1, 1, 1, 2, 2, 2, 2, 2, 3))
                    .capPolicy("ReplaceOldest")
                    .placement("LookPoint")
                    .range(12.0f)
                    .pierceBlocks(ScaledFloat.perLevel(0, 0, 1, 1, 2, 2, 2, 2, 2, 3)),
                new NotifyAction("Summoned Blue")));

        // ---- Attune (Secondary, crouch variant): toggle the BlueAttuned flag --------------------
        addMove("Attune", move("Secondary")
            .variants("Sneaking")
            .cooldown(0.5f)
            .execute(
                techniqueGate(),
                new IfAction(new HasFlagAction("BlueAttuned"))
                    .then(
                        new ForEachTargetAction(new SelfQuery(), new FlagAction(false).flag("BlueAttuned")),
                        new PlaySoundAction("SFX_Avatar_Powers_Disable_Local", Anchor.Caster).mode(PlaySoundAction.Mode.Local),
                        new NotifyAction("BlueAttuned, clearing flag"))
                    .otherwise(
                        new ForEachTargetAction(new SelfQuery(), new FlagAction(true).flag("BlueAttuned")),
                        new PlaySoundAction("SFX_Avatar_Powers_Enable_Local", Anchor.Caster).mode(PlaySoundAction.Mode.Local),
                        new SpawnModelParticleAction("Potion_Health_Implosion").target(Anchor.Self).scale(0.8f).yOffset(1.0f),
                        new NotifyAction("setting Blue Attuned flag"))));

        // ---- Grab (Secondary): seize the orb under your crosshair, retarget the bar -------------
        addMove("Grab", move("Secondary")
            .cooldown(0.4f)
            .unlock(new AbilityLevelRequirement("code_pull_orb", 2))
            .execute(
                techniqueGate(),
                new QueryGuard(grabRay()),
                new ForEachTargetAction(grabRay(),
                    new StopProjectileAction(),
                    new CaptureRefAction("Controlled").ref(Anchor.Targets),
                    new SpawnParticleAction("Potion_Health_Implosion").target(Anchor.Targets).scale(0.8f),
                    new PlaySoundAction("SFX_Avatar_Powers_Enable_Local", Anchor.Caster).mode(PlaySoundAction.Mode.Local),
                    new NotifyAction("Controlling Blue")),
                SetMoveSlotAction.set("Primary", "Launch"),
                SetMoveSlotAction.set("Secondary", "Release")));

        // ---- Release (Secondary, bound): let the controlled orb go, reset the bar ---------------
        addMove("Release", move("Secondary")
            .cooldown(0.2f)
            .execute(
                techniqueGate(),
                // ConsumeRef emits the controlled orb as the target, or (no orb) heals the bar and aborts.
                new ConsumeRefAction("Controlled")
                    .onFail(SetMoveSlotAction.resetAll(), new NotifyAction("No controlled blue - bar reset")),
                new PlaySoundAction("SFX_Avatar_Powers_Disable_Local", Anchor.Caster).mode(PlaySoundAction.Mode.Local),
                SetMoveSlotAction.resetAll(),
                new NotifyAction("Released blue, reset bar")));

        // ---- Launch (Primary, bound): fire the controlled orb -----------------------------------
        addMove("Launch", move("Primary")
            .cooldown(1.0f)
            .unlock(new AbilityLevelRequirement("code_pull_orb", 3))
            .execute(
                techniqueGate(),
                // Peek (consumeSlot false): a failed IAbilityCost must leave the orb controlled; launching turns
                // it into a projectile the ref self-prunes, so there is nothing to clear on success.
                new ConsumeRefAction("Controlled").consumeSlot(false)
                    .onFail(SetMoveSlotAction.resetAll(), new NotifyAction("No controlled blue - bar reset")),
                new CostAction(new StatCost("CursedEnergy", ScaledFloat.of(40f)).modifier("ArcaneCost"), true),
                new PlaySoundAction("SFX_Portal_Neutral_Open", Anchor.Caster),
                new LaunchConstructAction("arcane_blue_orb").speed(26f).hitRadius(1f).pierce().stopOnBlocks().lifetimeSeconds(6f),
                new SpawnParticleAction("VoidImpact").target(Anchor.Targets).scale(1.2f),
                new NotifyAction("Launching blue"),
                SetMoveSlotAction.resetAll()));
    }

    /** Aim ray over the caster's own blue orbs (Grab). */
    private static RayQuery grabRay()
    {
        return new RayQuery(ScaledFloat.of(30f), 0.75f)
            .filter(new ConstructFilter().ownedByCaster(true).group("arcane_blue"));
    }
}
