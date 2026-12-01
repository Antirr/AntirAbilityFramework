package me.antir.abilityframework.builtin.ability3.authoring;

import me.antir.abilityframework.builtin.ability3.core.action.Anchor;
import me.antir.abilityframework.builtin.ability3.core.action.combat.ApplyEffectAction;
import me.antir.abilityframework.builtin.ability3.core.action.motion.ApplyVelocityAction;
import me.antir.abilityframework.builtin.ability3.core.action.fx.CameraShakeAction;
import me.antir.abilityframework.builtin.ability3.core.action.control.ChannelAction;
import me.antir.abilityframework.builtin.ability3.core.action.control.ForEachTargetAction;
import me.antir.abilityframework.builtin.ability3.core.action.motion.FreezeAction;
import me.antir.abilityframework.builtin.ability3.core.action.motion.HoldInFrontAction;
import me.antir.abilityframework.builtin.ability3.core.action.ui.NotifyAction;
import me.antir.abilityframework.builtin.ability3.core.action.fx.PlayAnimationAction;
import me.antir.abilityframework.builtin.ability3.core.action.fx.PlaySoundAction;
import me.antir.abilityframework.builtin.ability3.core.action.combat.RemoveEffectAction;
import me.antir.abilityframework.builtin.ability3.core.action.state.CaptureRefAction;
import me.antir.abilityframework.builtin.ability3.core.action.state.ConsumeRefAction;
import me.antir.abilityframework.builtin.ability3.core.action.fx.SpawnParticleAction;
import me.antir.abilityframework.builtin.ability3.core.action.control.StopRunnersAction;
import me.antir.abilityframework.builtin.ability3.core.action.guard.QueryGuard;
import me.antir.abilityframework.builtin.ability3.core.query.RayQuery;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability3.data.asset.MoveDef;

import java.util.Map;

/**
 * PROOF + LEGACY EXAMPLE — the telekinesis moveset authored ENTIRELY in code (pure {@code new
 * XAction(...)} object graph, no JSON), registered as {@code code_rt_grab}.
 *
 * <p>Grab stores the held victim on the caster BY REFERENCE ({@code CaptureRef "Grabbed"}); Throw and
 * Release read it back with {@code ConsumeRef "Grabbed"} — a hit emits the entity as the target and
 * clears the slot, a miss runs OnFail and aborts the move (no marker, no world scan). Throw still uses
 * the engine-knockback launch ({@link ApplyVelocityAction} → KnockbackComponent); the fuller design in
 * {@code rt_grab.json} adds a random hold shoulder and our own {@code ThrowEntity}/{@code ThrownMotion}
 * driver instead of raw knockback.
 */
public final class CodeRtGrab extends AbilityAsset
{
    public CodeRtGrab()
    {
        super("code_rt_grab");
        addTag("Ability").addChild("RunnerTest");
    }

    @Override
    protected void defineMoves()
    {
        // ---- Grab (Use): channel a grip, hold the target under your aim -------------------------
        addMove("Grab", move("Use")
            .cooldown(0.5f)
            .execute(
                new QueryGuard(new RayQuery(ScaledFloat.of(6.0f), 1.0f)),
                new PlayAnimationAction("Interact").sendToSelf(true),
                new PlaySoundAction("SFX_Portal_Neutral_Open", Anchor.Caster),
                new SpawnParticleAction("Shield_Block").target(Anchor.Caster).yOffset(1.0).color("cyan"),
                new ChannelAction().lane("Grip").band("ActiveState").duration(0f).interval(1.0f).interruptible(false)
                    .binds(Map.of("Primary", "Throw", "Secondary", "Release"))
                    .onStart(new NotifyAction("Gripping: Primary=Throw, Secondary=Release"))
                    .onEnd(new NotifyAction("Grip ended")),
                new ForEachTargetAction(new RayQuery(ScaledFloat.of(6.0f), 1.0f),
                    // Store the grabbed entity ON THE CASTER by reference (no marker, no later scan);
                    // Throw/Release read it back and abort if it's gone.
                    new CaptureRefAction("Grabbed").ref(Anchor.Targets),
                    new ApplyEffectAction("AAF_Grabbed", ScaledFloat.of(12f)).target(Anchor.Targets),
                    new ChannelAction().on("Target").lane("Held").band("ActiveState").duration(0f).interval(0.05f).interruptible(false)
                        .onTick(new HoldInFrontAction(2.0f).gain(0.5f).maxSpeed(2.5f).holdHeight(1.3f))
                        .onEnd(
                            new FreezeAction(false).target(Anchor.Self),
                            new RemoveEffectAction("AAF_Grabbed").target(Anchor.Self)),
                    new SpawnParticleAction("Impact_Poison").target(Anchor.Targets).faceCaster(true).yOffset(1.0).color("cyan"),
                    new NotifyAction("You are GRABBED - held in the air, movement + suspending casts locked. Cast rt_escape to break free.").target(NotifyAction.Target.Targets),
                    new NotifyAction("Grabbed! Primary=Throw, Secondary=Release"))
                    .onFail(
                        new StopRunnersAction("Grip"),
                        new NotifyAction("Nothing in reach - grip dropped"))));

        // ---- Jab (Primary): idle poke when nothing is gripped ------------------------------------
        addMove("Jab", move("Primary")
            .cooldown(0.3f)
            .execute(
                new PlaySoundAction("SFX_Light_Melee_T1_Lunge", Anchor.Caster).volume(0.6f),
                new NotifyAction("jab (grab something with Use, then Primary throws it)")));

        // ---- Guard (Secondary): idle guard when nothing is gripped -------------------------------
        addMove("Guard", move("Secondary")
            .cooldown(0.3f)
            .execute(
                new PlayAnimationAction("Guard").sendToSelf(true),
                new NotifyAction("guard (while gripping, Secondary releases instead)")));

        // ---- Throw (bound, no slot): launch the held victim --------------------------------------
        addMove("Throw", new MoveDef()
            .cooldown(0.3f)
            .execute(
                new PlayAnimationAction("SwingUpLeft").sendToSelf(true),
                new PlaySoundAction("SFX_Light_Melee_T1_Lunge", Anchor.Caster),
                new CameraShakeAction("Impact_Light").target(Anchor.Caster),
                // Find the grabbed entity by reference; if it's gone the throw fails and aborts.
                new ConsumeRefAction("Grabbed").onFail(
                    new NotifyAction("Nothing held to throw"),
                    new StopRunnersAction("Grip").mode("Complete")),
                new RemoveEffectAction("AAF_Grabbed").target(Anchor.Targets),
                new FreezeAction(false).target(Anchor.Targets),
                new ApplyEffectAction("AAF_Thrown", ScaledFloat.of(3f)).target(Anchor.Targets),
                new ChannelAction().on("Target").lane("Thrown").band("ActiveState").duration(3.0f).interval(0.5f).interruptible(false)
                    .onEnd(new RemoveEffectAction("AAF_Thrown").target(Anchor.Self)),
                new ApplyVelocityAction().forward(80f).up(7f).space(ApplyVelocityAction.Space.Look)
                    .fromCaster(true).target(Anchor.Targets).mode(ApplyVelocityAction.Mode.Set),
                new SpawnParticleAction("Mace_Signature_Ground_Hit").target(Anchor.Targets).color("cyan"),
                new NotifyAction("THROWN! Movement + suspending casts locked - rt_escape cancels it and stops your momentum.").target(NotifyAction.Target.Targets),
                new StopRunnersAction("Grip").mode("Complete")));

        // ---- Release (bound, no slot): drop the held victim --------------------------------------
        addMove("Release", new MoveDef()
            .cooldown(0.2f)
            .execute(
                new PlaySoundAction("SFX_Avatar_Powers_Disable_Local", Anchor.Caster).mode(PlaySoundAction.Mode.Local),
                new ConsumeRefAction("Grabbed").onFail(
                    new StopRunnersAction("Grip").mode("Complete"),
                    new NotifyAction("Nothing held to release")),
                new RemoveEffectAction("AAF_Grabbed").target(Anchor.Targets),
                new FreezeAction(false).target(Anchor.Targets),
                new ApplyVelocityAction().forward(0f).target(Anchor.Targets).mode(ApplyVelocityAction.Mode.Set),
                new NotifyAction("Released").target(NotifyAction.Target.Targets),
                new StopRunnersAction("Grip").mode("Complete")));
    }
}
