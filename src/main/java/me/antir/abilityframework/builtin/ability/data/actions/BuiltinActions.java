package me.antir.abilityframework.builtin.ability.data.actions;

import me.antir.abilityframework.builtin.ability.data.actions.control.Branch;
import me.antir.abilityframework.builtin.ability.data.actions.control.Code;
import me.antir.abilityframework.builtin.ability.data.actions.control.Chance;
import me.antir.abilityframework.builtin.ability.data.actions.control.Random;
import me.antir.abilityframework.builtin.ability.data.actions.control.Roll;
import me.antir.abilityframework.builtin.ability.data.actions.control.Interrupt;
import me.antir.abilityframework.builtin.ability.data.actions.control.RunCommand;
import me.antir.abilityframework.builtin.ability.data.actions.control.RunInteraction;
import me.antir.abilityframework.builtin.ability.data.actions.control.Stop;
import me.antir.abilityframework.builtin.ability.data.actions.effect.AddStatModifier;
import me.antir.abilityframework.builtin.ability.data.actions.effect.ApplyEffect;
import me.antir.abilityframework.builtin.ability.data.actions.effect.ApplyVelocity;
import me.antir.abilityframework.builtin.ability.data.actions.effect.Fly;
import me.antir.abilityframework.builtin.ability.data.actions.effect.ClearEffects;
import me.antir.abilityframework.builtin.ability.data.actions.effect.TypeDamage;
import me.antir.abilityframework.builtin.ability.data.actions.combat.Guard;
import me.antir.abilityframework.builtin.ability.data.actions.combat.Parry;
import me.antir.abilityframework.builtin.ability.data.actions.combat.Perilous;
import me.antir.abilityframework.builtin.ability.data.actions.effect.DealDamage;
import me.antir.abilityframework.builtin.ability.data.actions.effect.GiveItem;
import me.antir.abilityframework.builtin.ability.data.actions.effect.Knockback;
import me.antir.abilityframework.builtin.ability.data.actions.effect.Pull;
import me.antir.abilityframework.builtin.ability.data.actions.effect.Repel;
import me.antir.abilityframework.builtin.ability.data.actions.effect.Movement;
import me.antir.abilityframework.builtin.ability.data.actions.effect.TakeItem;
import me.antir.abilityframework.builtin.ability.data.actions.effect.Warp;
import me.antir.abilityframework.builtin.ability.data.actions.environment.Crater;
import me.antir.abilityframework.builtin.ability.data.actions.environment.BreakBlock;
import me.antir.abilityframework.builtin.ability.data.actions.environment.Explosion;
import me.antir.abilityframework.builtin.ability.data.actions.environment.PlaceBlock;
import me.antir.abilityframework.builtin.ability.data.actions.environment.Move;
import me.antir.abilityframework.builtin.ability.data.actions.environment.Enclose;
import me.antir.abilityframework.builtin.ability.data.actions.environment.Spawn;
import me.antir.abilityframework.builtin.ability.data.actions.environment.SwapBlock;
import me.antir.abilityframework.builtin.ability.data.actions.environment.Volley;
import me.antir.abilityframework.builtin.ability.data.actions.environment.Dismiss;
import me.antir.abilityframework.builtin.ability.data.actions.environment.Lifetime;
import me.antir.abilityframework.builtin.ability.data.actions.summon.CaptureSummon;
import me.antir.abilityframework.builtin.ability.data.actions.summon.CommandSummon;
import me.antir.abilityframework.builtin.ability.data.actions.summon.GrantTame;
import me.antir.abilityframework.builtin.ability.data.actions.summon.Recall;
import me.antir.abilityframework.builtin.ability.data.actions.summon.SummonNpc;
import me.antir.abilityframework.builtin.ability.data.actions.effect.ModifyAttribute;
import me.antir.abilityframework.builtin.ability.data.actions.effect.ModifyStat;
import me.antir.abilityframework.builtin.ability.data.actions.effect.RemoveEffect;
import me.antir.abilityframework.builtin.ability.data.actions.control.HasEffect;
import me.antir.abilityframework.builtin.ability.data.actions.marker.Cancel;
import me.antir.abilityframework.builtin.ability.data.actions.marker.Mark;
import me.antir.abilityframework.builtin.ability.data.actions.marker.Raise;
import me.antir.abilityframework.builtin.ability.data.actions.marker.SetSignal;
import me.antir.abilityframework.builtin.ability.data.actions.marker.Unmark;
import me.antir.abilityframework.builtin.ability.data.actions.state.Attach;
import me.antir.abilityframework.builtin.ability.data.actions.state.Augment;
import me.antir.abilityframework.builtin.ability.data.actions.state.InputOverlay;
import me.antir.abilityframework.builtin.ability.data.actions.state.GrantExperience;
import me.antir.abilityframework.builtin.ability.data.actions.control.OnCooldown;
import me.antir.abilityframework.builtin.ability.data.actions.control.Require;
import me.antir.abilityframework.builtin.ability.data.actions.resource.AttributeCost;
import me.antir.abilityframework.builtin.ability.data.actions.resource.CooldownCost;
import me.antir.abilityframework.builtin.ability.data.actions.resource.DataCost;
import me.antir.abilityframework.builtin.ability.data.actions.resource.Costs;
import me.antir.abilityframework.builtin.ability.data.actions.resource.GateCost;
import me.antir.abilityframework.builtin.ability.data.actions.resource.Fuel;
import me.antir.abilityframework.builtin.ability.data.actions.resource.ModifyCooldown;
import me.antir.abilityframework.builtin.ability.data.actions.resource.StatCost;
import me.antir.abilityframework.builtin.ability.data.actions.resource.TriggerCooldown;
import me.antir.abilityframework.builtin.ability.data.query.sources.BuiltinQuerySources;
import me.antir.abilityframework.builtin.ability.data.actions.selection.ForEach;
import me.antir.abilityframework.builtin.ability.data.actions.selection.Hold;
import me.antir.abilityframework.builtin.ability.data.actions.selection.Tell;
import me.antir.abilityframework.builtin.ability.data.actions.selection.Query;
import me.antir.abilityframework.builtin.ability.data.actions.selection.Selector;
import me.antir.abilityframework.builtin.ability.data.actions.state.Block;
import me.antir.abilityframework.builtin.ability.data.actions.state.Modifier;
import me.antir.abilityframework.builtin.ability.data.actions.state.Modify;
import me.antir.abilityframework.builtin.ability.data.actions.state.TakeAim;
import me.antir.abilityframework.builtin.ability.data.actions.state.Progress;
import me.antir.abilityframework.builtin.ability.data.actions.state.SetState;
import me.antir.abilityframework.builtin.ability.data.actions.state.Suppress;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Channel;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Charge;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Delay;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Windup;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Pulse;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Task;
import me.antir.abilityframework.builtin.ability.data.actions.ui.Hud;
import me.antir.abilityframework.builtin.ability.data.actions.ui.Notify;
import me.antir.abilityframework.builtin.ability.data.actions.ui.OpenPage;
import me.antir.abilityframework.builtin.ability.data.actions.visual.Animation;
import me.antir.abilityframework.builtin.ability.data.actions.visual.AttachParticle;
import me.antir.abilityframework.builtin.ability.data.actions.visual.ScreenShake;
import me.antir.abilityframework.builtin.ability.data.actions.visual.Sound;
import me.antir.abilityframework.builtin.ability.data.actions.visual.ShowShape;
import me.antir.abilityframework.builtin.ability.data.actions.visual.SpawnParticle;
import me.antir.abilityframework.builtin.ability.data.actions.visual.StopAnimation;
import me.antir.abilityframework.builtin.ability.data.actions.visual.StopParticle;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

/**
 * Manifest of the vocabulary the framework ships: each spelling paired with the class whose
 * {@code compile} method reads it. Kept explicit (not an annotation scan) so registration order is
 * deterministic. Host projects register their own verbs the same way.
 */
public final class BuiltinActions
{
    private BuiltinActions() {}

    /** Called once, from module setup, before anything compiles. */
    public static void register()
    {
        // ======================== PHASES ========================
        AbilityVocabulary.registerAction("Charge", Charge::compile);
        AbilityVocabulary.registerAction("Channel", Channel::compile);
        AbilityVocabulary.registerAction("Windup", Windup::compile);
        AbilityVocabulary.registerAction("Delay", Delay::compile);

        // ======================== CONTROL FLOW ========================
        AbilityVocabulary.registerAction("If", Branch::compile);
        AbilityVocabulary.registerAction("Stop", Stop::compile);
        AbilityVocabulary.registerAction("Code", Code::compile);
        AbilityVocabulary.registerAction("Interrupt", Interrupt::compile);

        // One-way hand-offs: neither can be waited on nor reports back. RunInteraction is the only
        // route to model trails, client-resolved first-person particles and zoom; RunCommand is the
        // last-resort escape hatch.
        AbilityVocabulary.registerAction("RunInteraction", RunInteraction::compile);
        AbilityVocabulary.registerAction("RunCommand", RunCommand::compile);

        // ======================== STATE ========================
        AbilityVocabulary.registerAction("Modify", Modify::compile);
        AbilityVocabulary.registerAction("TakeAim", TakeAim::compile);
        AbilityVocabulary.registerAction("State", SetState::compile);
        AbilityVocabulary.registerAction("Block", Block::compile);
        AbilityVocabulary.registerAction("Unblock", Block::compileClear);
        AbilityVocabulary.registerAction("Modifier", Modifier::compile);
        AbilityVocabulary.registerAction("Augment", Augment::compile);
        AbilityVocabulary.registerAction("Unaugment", Augment::compileClear);

        AbilityVocabulary.registerAction("InputOverlay", InputOverlay::compile);
        AbilityVocabulary.registerAction("Progress", Progress::compile);
        AbilityVocabulary.registerAction("GrantExperience", GrantExperience::compile);

        // ======================== SELECTION ========================
        AbilityVocabulary.registerAction("Selector", Selector::compile);

        AbilityVocabulary.registerAction("Query", Query::compile);
        AbilityVocabulary.registerAction("ForEach", ForEach::compile);

        AbilityVocabulary.registerAction("Hold", Hold::compile);
        AbilityVocabulary.registerAction("Drop", Hold::compileDrop);
        AbilityVocabulary.registerAction("Tell", Tell::compile);

        // Guards refuse rather than branch. They are not costs: a Resources block is hoisted to the
        // activation gate, and a selector option's has-work test hoisted there would refuse the
        // whole ability.
        AbilityVocabulary.registerAction("Require", Require::compile);
        AbilityVocabulary.registerAction("HasEffect", HasEffect::compile);
        AbilityVocabulary.registerAction("OnCooldown", OnCooldown::compile);

        // ======================== ENTITY OUTCOMES ========================
        AbilityVocabulary.registerAction("ModifyStat", ModifyStat::compile);
        AbilityVocabulary.registerAction("AddStatModifier", AddStatModifier::compile);
        AbilityVocabulary.registerAction("ModifyAttribute", ModifyAttribute::compile);
        AbilityVocabulary.registerAction("ApplyEffect", ApplyEffect::compile);
        AbilityVocabulary.registerAction("RemoveEffect", RemoveEffect::compile);
        AbilityVocabulary.registerAction("ClearEffects", ClearEffects::compile);
        AbilityVocabulary.registerAction("DealDamage", DealDamage.F);
        AbilityVocabulary.registerAction("TypeDamage", TypeDamage::compile);
        AbilityVocabulary.registerAction("ClearDamageType", TypeDamage::compileClear);
        // Knockback is the damage pipeline's lease (gravity-arced, resistance aware, silently x25 on
        // the horizontal). ApplyVelocity writes the physics velocity directly.
        AbilityVocabulary.registerAction("Knockback", Knockback::compile);
        AbilityVocabulary.registerAction("ApplyVelocity", ApplyVelocity.F);
        AbilityVocabulary.registerAction("Pull", Pull.F);
        AbilityVocabulary.registerAction("EndPull", Pull::compileEnd);
        AbilityVocabulary.registerAction("Repel", Repel.F);
        AbilityVocabulary.registerAction("EndRepel", Repel::compileEnd);
        AbilityVocabulary.registerAction("WidenRepel", Repel.WidenRepel.F);
        AbilityVocabulary.registerAction("Guard", Guard.F);
        AbilityVocabulary.registerAction("EndGuard", Guard::compileEnd);
        AbilityVocabulary.registerAction("Parry", Parry.F);
        AbilityVocabulary.registerAction("EndParry", Parry::compileEnd);
        AbilityVocabulary.registerAction("Perilous", Perilous.F);
        AbilityVocabulary.registerAction("EndPerilous", Perilous::compileEnd);
        AbilityVocabulary.registerAction("Fly", Fly::compile);
        AbilityVocabulary.registerAction("Teleport", Warp::compile);
        AbilityVocabulary.registerAction("Movement", Movement::compile);
        AbilityVocabulary.registerAction("ResetMovement", Movement::compileClear);

        // TakeItem is a verb, not a resource kind: a Resources block is paid at the gate, before any
        // sweep could decide whether the reagent is spent.
        AbilityVocabulary.registerAction("GiveItem", GiveItem::compile);
        AbilityVocabulary.registerAction("TakeItem", TakeItem::compile);

        // ======================== WORLD OUTCOMES ========================
        AbilityVocabulary.registerAction("Spawn", Spawn::compile);
        AbilityVocabulary.registerAction("Volley", Volley::compile);
        AbilityVocabulary.registerAction("Dismiss", Dismiss::compile);
        AbilityVocabulary.registerAction("Lifetime", Lifetime::compile);
        AbilityVocabulary.registerAction("SummonNpc", SummonNpc::compile);
        AbilityVocabulary.registerAction("Recall", Recall::compile);
        AbilityVocabulary.registerAction("CaptureSummon", CaptureSummon::compile);
        AbilityVocabulary.registerAction("CommandSummon", CommandSummon::compile);
        AbilityVocabulary.registerAction("GrantTame", GrantTame::compile);
        AbilityVocabulary.registerAction("Enclose", Enclose::compile);
        AbilityVocabulary.registerAction("Move", Move::compile);

        AbilityVocabulary.registerAction("BreakBlock", BreakBlock::compile);
        AbilityVocabulary.registerAction("PlaceBlock", PlaceBlock::compile);
        AbilityVocabulary.registerAction("SwapBlock", SwapBlock::compile);
        AbilityVocabulary.registerAction("Explosion", Explosion.F);
        AbilityVocabulary.registerAction("Crater", Crater::compile);

        // ======================== PRESENTATION ========================
        // Packets only: no world state, nothing ticks, nothing to undo. Receivers are an Audience
        // (caster vs onlooker) because the server never knows a player's camera perspective.
        AbilityVocabulary.registerAction("PlayAnimation", Animation::compile);
        AbilityVocabulary.registerAction("StopAnimation", StopAnimation::compile);
        AbilityVocabulary.registerAction("PlaySound", Sound::compile);
        AbilityVocabulary.registerAction("Notify", Notify::compile);

        // Not fire-and-forget: opening a page refuses by default while another is up.
        AbilityVocabulary.registerAction("OpenPage", OpenPage::compile);
        AbilityVocabulary.registerAction("ClosePage", OpenPage::compileClose);

        // Host projects fill the HUD table through AbilityModule.registerHud.
        AbilityVocabulary.registerAction("Hud", Hud::compile);
        AbilityVocabulary.registerAction("HideHud", Hud::compileHide);

        // ======================== RANDOMNESS ========================
        // Chance gates, Random branches, Roll stores a number. All draw from AbilityContext.rng(),
        // seeded per cast, caster and tick.
        AbilityVocabulary.registerAction("Chance", Chance::compile);
        AbilityVocabulary.registerAction("Random", Random::compile);
        AbilityVocabulary.registerAction("Roll", Roll::compile);

        // ======================== PARTICLES ========================
        AbilityVocabulary.registerAction("SpawnParticle", SpawnParticle::compile);
        AbilityVocabulary.registerAction("AttachParticle", AttachParticle::compile);

        AbilityVocabulary.registerAction("ShowShape", ShowShape::compile);
        // Not the engine's Trail asset, which has no spawn packet and is reachable only through
        // RunInteraction.
        AbilityVocabulary.registerAction("Trail", AttachParticle::compileTrail);
        AbilityVocabulary.registerAction("StopParticle", StopParticle::compile);

        AbilityVocabulary.registerAction("ScreenShake", ScreenShake::compile);

        // ======================== MARKS ========================
        AbilityVocabulary.registerAction("Mark", Mark::compile);
        AbilityVocabulary.registerAction("Unmark", Unmark::compile);
        AbilityVocabulary.registerAction("Cancel", Cancel::compile);
        AbilityVocabulary.registerAction("SetSignal", SetSignal::compile);
        AbilityVocabulary.registerAction("Signal", Raise::compile);

        AbilityVocabulary.registerAction("AddComponent", Attach::compile);
        AbilityVocabulary.registerAction("RemoveComponent", Attach::compileRemove);

        AbilityVocabulary.registerAction("Suppress", Suppress::compile);
        AbilityVocabulary.registerAction("Unsuppress", Suppress::compileLift);

        // ======================== BACKGROUND WORK ========================
        AbilityVocabulary.registerAction("Pulse", Pulse::compile);
        AbilityVocabulary.registerAction("StopPulse", Pulse::compileStop);

        AbilityVocabulary.registerAction("Task", Task::compile);
        AbilityVocabulary.registerAction("CancelTask", Task::compileCancel);

        // ======================== RESOURCES ========================
        AbilityVocabulary.registerAction("Resources", Costs::compile);
        AbilityVocabulary.registerAction("TriggerCooldown", TriggerCooldown::compile);
        AbilityVocabulary.registerAction("ModifyCooldown", ModifyCooldown::compile);

        AbilityVocabulary.registerAction("Fuel", Fuel::compile);

        // Cost kinds and query sources must be registered before the first ability file compiles.
        AbilityVocabulary.registerCost("Stat", StatCost::compile);
        AbilityVocabulary.registerCost("Data", DataCost::compile);
        AbilityVocabulary.registerCost("Attribute", AttributeCost::compile);
        AbilityVocabulary.registerCost("Cooldown", CooldownCost::compile);

        AbilityVocabulary.registerCost("Gate", GateCost::compile);

        BuiltinQuerySources.register();
    }
}
