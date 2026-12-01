package me.antir.abilityframework.builtin.ability3.authoring;

import me.antir.abilityframework.builtin.ability3.core.action.Anchor;
import me.antir.abilityframework.builtin.ability3.core.action.control.ForEachTargetAction;
import me.antir.abilityframework.builtin.ability3.core.action.motion.KnockbackAction;
import me.antir.abilityframework.builtin.ability3.core.action.ui.NotifyAction;
import me.antir.abilityframework.builtin.ability3.core.action.fx.PlayAnimationAction;
import me.antir.abilityframework.builtin.ability3.core.action.fx.PlaySoundAction;
import me.antir.abilityframework.builtin.ability3.core.action.fx.SpawnParticleAction;
import me.antir.abilityframework.builtin.ability3.core.query.SphereQuery;
import me.antir.abilityframework.builtin.ability3.data.asset.MoveDef;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;

/**
 * PROTOTYPE / proof — a MULTI-MOVE ability authored fully in code (the rt_grab / Pull_Orb shape),
 * built from the {@link #move} factory + {@link MoveDef}
 * fluent builder and pure {@code new XAction(...)} constructors. No JSON file.
 *
 * <p>Answers "what about moves, states, actions?": moves are added in {@link #defineMoves()} with
 * {@code addMove(name, move(slot)…)}; each move's {@code Execute} is a plain action array using the
 * same action objects a JSON {@code "Execute"} would decode to. Nested {@code ForEachTarget} takes a
 * query + child actions exactly like its JSON form.
 *
 * <p>(The full rt_grab additionally needs the channel/telekinesis actions — {@code Channel},
 * {@code HoldInFront}, {@code StopRunners} — and query filters, which get the same constructor
 * treatment; this class demonstrates the moveset scaffolding + the leaf actions already wired.)
 */
public final class CodeMovesetDemo extends AbilityAsset
{
    public CodeMovesetDemo()
    {
        super("code_moveset_demo", "Demo");
        addTag("Category").addChild("Melee");
        withMaxLevel(3);
    }

    @Override
    protected void defineMoves()
    {
        // Primary: a slam — animation + sound on the caster, then an AoE knockback + FX + toast.
        addMove("Slam", move("Primary")
            .cooldown(0.6f)
            .execute(
                new PlayAnimationAction("SwingUpLeft").sendToSelf(true),
                new PlaySoundAction("SFX_Light_Melee_T1_Lunge", Anchor.Caster),
                new ForEachTargetAction(new SphereQuery(ScaledFloat.of(4.0f), false),
                    new KnockbackAction(ScaledFloat.of(2.0f), ScaledFloat.of(0.8f)),
                    new SpawnParticleAction("Mace_Signature_Ground_Hit").color("cyan").target(Anchor.Targets),
                    new NotifyAction("Slammed!").target(NotifyAction.Target.Targets))));

        // Secondary: a shout — pure feedback, no targets.
        addMove("Shout", move("Secondary")
            .cooldown(0.3f)
            .execute(
                new PlaySoundAction("SFX_Portal_Neutral_Open", Anchor.Caster),
                new NotifyAction("Shout! (Primary slams nearby entities)")));
    }
}
