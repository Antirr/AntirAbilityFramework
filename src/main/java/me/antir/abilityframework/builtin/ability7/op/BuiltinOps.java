package me.antir.abilityframework.builtin.ability7.op;

import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;

/** The ops the framework ships, registered through the same door a host mod uses. */
public final class BuiltinOps
{
    private BuiltinOps() {}

    public static void register(AbilityExtensions ext)
    {
        // guards
        ext.op("If", GuardOps.IfSpec.CODEC, "Test");
        ext.op("Stop", GuardOps.StopSpec.CODEC, "When");
        ext.op("After", FlowOps.AfterSpec.CODEC, null);
        ext.op("Filter", GuardOps.FilterSpec.CODEC, "Test");
        ext.op("Chance", GuardOps.ChanceSpec.CODEC, "P");
        ext.mapOp("Cost", GuardOps.CostSpec.CODEC, "Stats");

        // targeting
        ext.op("Select", SelectOps.SelectSpec.CODEC, "Of");

        // per target
        ext.op("Damage", TargetOps.DamageSpec.CODEC, "Amount");
        ext.op("Heal", TargetOps.HealSpec.CODEC, "Amount");
        ext.op("AddStat", TargetOps.AddStatSpec.CODEC, null);
        ext.op("Knockback", TargetOps.KnockbackSpec.CODEC, "Strength");
        ext.op("HitInterrupt", TargetOps.HitInterruptSpec.CODEC, "On");
        ext.op("Pull", MotionOps.PullSpec.CODEC, "Time");
        ext.op("EndPull", MotionOps.EndPullSpec.CODEC, null);
        ext.op("Yank", TargetOps.PullSpec.CODEC, "Strength");
        ext.op("Repel", MotionOps.RepelSpec.CODEC, "Radius");
        ext.op("WidenRepel", MotionOps.WidenRepelSpec.CODEC, "By");
        ext.op("EndRepel", MotionOps.EndRepelSpec.CODEC, null);
        ext.op("Teleport", MotionOps.TeleportSpec.CODEC, "To");
        ext.op("Exchange", MotionOps.ExchangeSpec.CODEC, "With");
        ext.op("AimBlock", BlockOps.AimBlockSpec.CODEC, "Range");
        ext.op("SwapBlock", BlockOps.SwapBlockSpec.CODEC, null);
        ext.op("ModifyAttribute", AttributeOps.ModifySpec.CODEC, null);
        ext.op("AddResource", AttributeOps.ResourceSpec.CODEC, null);
        ext.op("TypeDamage", DamageTypeOps.TypeSpec.CODEC, null);
        ext.op("ClearDamageType", DamageTypeOps.ClearSpec.CODEC, "Source");
        ext.op("Velocity", TargetOps.VelocitySpec.CODEC, "Forward");
        ext.op("Dash", CombatOps.DashSpec.CODEC, "Force");
        ext.op("Invulnerable", CombatOps.InvulnerableSpec.CODEC, "Seconds");
        ext.op("Effect", TargetOps.EffectSpec.CODEC, "Id");
        ext.op("RemoveEffect", TargetOps.RemoveEffectSpec.CODEC, "Id");
        ext.op("Status", TargetOps.StatusSpec.CODEC, "Id");
        ext.op("ClearStatus", TargetOps.ClearStatusSpec.CODEC, "Id");

        // defences (typed statuses; ClearStatus drops them)
        ext.op("Guard", DefenceOps.GuardSpec.CODEC, "Amount");
        ext.op("Parry", DefenceOps.ParrySpec.CODEC, "Seconds");
        ext.op("Stun", DefenceOps.StunSpec.CODEC, "Seconds");
        ext.op("Perilous", DefenceOps.PerilousSpec.CODEC, "Seconds");

        // entities, vars, the cast
        ext.op("Spawn", EntityOps.SpawnSpec.CODEC, "Entity");
        ext.op("Send", EntityOps.SendSpec.CODEC, "Event");
        ext.mapOp("SetVar", EntityOps.VarSpec.SET_CODEC, "Vars");
        ext.mapOp("AddVar", EntityOps.VarSpec.ADD_CODEC, "Vars");
        ext.op("SetState", EntityOps.SetStateSpec.CODEC, "State");
        ext.op("End", EntityOps.EndSpec.CODEC, "Reason");
        ext.op("Recall", EntityOps.RecallSpec.CODEC, "Group");
        ext.op("Dispel", EntityOps.DispelSpec.CODEC, "Labels");
        ext.op("Seize", EntityOps.SeizeSpec.CODEC, "Become");
        ext.op("Become", EntityOps.BecomeSpec.CODEC, "Entity");
        ext.op("Hold", RefOps.HoldSpec.CODEC, "Ref");
        ext.op("Unhold", RefOps.UnholdSpec.CODEC, "Ref");
        RefOps.register(ext);
        StatTerms.register(ext);
        ItemOps.registerTerms(ext);
        PoolOps.register(ext);
        SealOps.register(ext);
        ext.op("Tell", EntityOps.TellSpec.CODEC, null);
        ext.op("Cooldown", EntityOps.CooldownSpec.CODEC, "Seconds");
        ext.op("CycleBar", LoadoutOps.CycleBarSpec.CODEC, "To");
        ext.op("Progress", ModeOps.ProgressSpec.CODEC, null);
        ext.op("Press", DeckOps.PressSpec.CODEC, "Token");

        // progression
        ext.op("GrantXp", ProgressOps.GrantXpSpec.CODEC, "Amount");
        ext.op("GrantLevels", ProgressOps.GrantLevelsSpec.CODEC, "Amount");
        ext.op("Learn", ProgressOps.LearnSpec.CODEC, "Ability");
        ext.op("Witness", ProgressOps.WitnessSpec.CODEC, "Ability");
        ext.op("Trigger", ProgressOps.TriggerSpec.CODEC, "Name");

        // modes
        ext.op("Mode", ModeOps.ModeSpec.CODEC, "To");
        ext.op("Toggle", ModeOps.ToggleSpec.CODEC, "Id");

        // terrain
        ext.op("BreakBlocks", WorldOps.BreakSpec.CODEC, null);
        ext.op("PlaceBlocks", WorldOps.PlaceSpec.CODEC, null);
        ext.op("Crater", WorldOps.CraterOpSpec.CODEC, null);
        ext.op("Explosion", WorldOps.ExplosionSpec.CODEC, "Radius");
        ext.op("Dome", WorldOps.DomeSpec.CODEC, null);

        // items
        ext.op("GiveItem", ItemOps.GiveSpec.CODEC, "Item");
        ext.op("TakeItem", ItemOps.TakeSpec.CODEC, "Item");
        ext.op("Drop", ItemOps.DropSpec.CODEC, "Item");
        ext.mapOp("AddItemExtension", ItemOps.AddExtensionSpec.CODEC, "Extensions");
        ext.op("RemoveItemExtension", ItemOps.RemoveExtensionSpec.CODEC, "Key");

        // presentation
        ext.op("Sound", FxOps.SoundSpec.CODEC, "Id");
        ext.op("Particle", FxOps.ParticleSpec.CODEC, "Id");
        ext.op("AttachParticle", VfxOps.AttachSpec.CODEC, "Id");
        ext.op("Trail", VfxOps.AttachSpec.TRAIL_CODEC, "Id");
        ext.op("StopParticle", VfxOps.StopSpec.CODEC, "Id");
        ext.op("ScreenShake", VfxOps.ShakeSpec.CODEC, "Effect");
        ext.op("ShowShape", VfxOps.ShowShapeSpec.CODEC, null);
        ext.op("Outline", VfxOps.OutlineSpec.CODEC, "Radius");
        ext.op("Animation", CombatOps.AnimationSpec.CODEC, "Id");
        ext.op("Notify", FxOps.NotifySpec.CODEC, "Text");
        ext.op("Chat", FxOps.ChatSpec.CODEC, "Text");
        ext.op("Log", FxOps.LogSpec.CODEC, "Value");
    }
}
