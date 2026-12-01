package me.antir.abilityframework.builtin.ability.npc.cae;

import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.CombatActionEvaluator;
import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.combatactions.CombatActionOption;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.valuestore.ValueStore;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.npc.NpcAbilities;
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntent;

import javax.annotation.Nonnull;

/**
 * CAE combat action {@code CastAbility}: presses an ability button.
 *
 * <pre>
 * // a tap
 * { "Type": "CastAbility", "Target": "Hostile", "Ability": "Jab" }
 * // a wind-up the evaluator waits out
 * { "Type": "CastAbility", "Target": "Self", "Ability": "Blade_Shrine", "ChargeSeconds": 2.5 }
 * // an open-ended hold, released by a ReleaseAbility option
 * { "Type": "CastAbility", "Target": "Hostile", "Ability": "Cursed_Energy_Bolt",
 *   "Input": "Secondary", "Hold": true, "MaxChargeSeconds": 4 }
 * // a loadout press: whatever slot 0 of the Technique bar holds
 * { "Type": "CastAbility", "Target": "Hostile", "Bar": "Technique", "Slot": 0, "Input": "Primary" }
 * </pre>
 *
 * <ul>
 * <li>A real press through the player request path, input held down, so charge ladders behave exactly
 *     as for a player.</li>
 * <li>{@code Slot} picks the ability (else {@code Ability}); {@code Input} picks its move via the bind
 *     table; {@code Move} names one directly (escape hatch, prefer {@code Input}).</li>
 * <li>A timed charge with {@code Target: Self} stays the evaluator's current action until the hold ends;
 *     other targets and {@code Hold} are fire-and-forget.</li>
 * </ul>
 */
public class CastAbilityCombatAction extends CombatActionOption
{
    @Nonnull
    public static final BuilderCodec<CastAbilityCombatAction> CODEC = BuilderCodec.builder(
            CastAbilityCombatAction.class, CastAbilityCombatAction::new, CombatActionOption.BASE_CODEC)
        .documentation("A combat action that presses an ability button: a tap, a timed wind-up, or an open-ended hold.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (o, s) -> o.ability = s, o -> o.ability)
        .documentation("The ability id to cast. Omit only when Slot names a loadout slot to press instead.")
        .add()
        .<String>append(new KeyedCodec<>("Move", Codec.STRING), (o, s) -> o.move = s, o -> o.move)
        .documentation("Cast this move by NAME, bypassing the bind table. Prefer Input — naming a move pins one row "
            + "of the table forever, so an ability whose primary means something different per stance has half of "
            + "itself unreachable. Use this only for a move no button binds.")
        .add()
        .<String>append(new KeyedCodec<>("Input", Codec.STRING), (o, s) -> o.inputName = s, o -> o.inputName)
        .documentation("Which button this press means — Primary, Secondary, Use, Pick. Selects among the ability's "
            + "moves through the same bind table a player's press walks. Omit to press the ability itself.")
        .add()
        .<Integer>append(new KeyedCodec<>("Slot", Codec.INTEGER), (o, v) -> o.slot = v != null ? v : -1, o -> o.slot < 0 ? null : o.slot)
        .documentation("Press this loadout slot instead of naming an ability, so whatever the NPC has equipped there "
            + "decides what casts.")
        .add()
        .<String>append(new KeyedCodec<>("Bar", Codec.STRING), (o, s) -> o.bar = s, o -> o.bar)
        .documentation("The bar a Slot press reads; omit for whichever bar is focused.")
        .add()
        .<String>append(new KeyedCodec<>("State", Codec.STRING), (o, s) -> o.state = s, o -> o.state)
        .documentation("Arm this stance on the ability before pressing, so the press resolves in the stance it just "
            + "chose. Runs the stance's own OnExit and OnEnter.")
        .add()
        .<Double>append(new KeyedCodec<>("ChargeSeconds", Codec.DOUBLE), (o, d) -> o.chargeSeconds = d, o -> o.chargeSeconds)
        .documentation("Hold the button down for this long, then let go (0 = a tap).")
        .add()
        .<Boolean>append(new KeyedCodec<>("Hold", Codec.BOOLEAN), (o, b) -> o.hold = b, o -> o.hold)
        .documentation("Hold open-endedly until a ReleaseAbility or StopAbility option, or MaxChargeSeconds.")
        .add()
        .<Double>append(new KeyedCodec<>("MaxChargeSeconds", Codec.DOUBLE), (o, d) -> o.maxChargeSeconds = d, o -> o.maxChargeSeconds)
        .documentation("Hold mode: let go automatically at this cap (0 = no cap).")
        .add()
        .<Boolean>append(new KeyedCodec<>("Forced", Codec.BOOLEAN), (o, b) -> o.forced = b, o -> o.forced)
        .documentation("Skip the loadout and the learned gate — item-bound cast semantics. Rarely right for a role, "
            + "whose kit has genuinely been granted.")
        .add()
        .build();

    protected String ability = "";
    protected String move = "";
    protected String inputName = "";
    protected String bar = "";
    protected String state = "";
    protected int slot = -1;
    protected double chargeSeconds;
    protected boolean hold;
    protected double maxChargeSeconds;
    protected boolean forced;

    /** Interned on first use. */
    private transient int input = -1;

    private int input()
    {
        if (this.input < 0) this.input = Inputs.indexOf(this.inputName);
        return this.input;
    }

    @Override
    public void execute(int index, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                        @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull ExecutionSupport executionSupport,
                        @Nonnull CombatActionEvaluator evaluator, ValueStore valueStore)
    {
        Ref<EntityStore> ref = archetypeChunk.getReferenceTo(index);
        NpcCastIntent intent = commandBuffer.ensureAndGetComponent(ref, NpcCastIntent.getComponentType());

        boolean waits = !this.hold && this.chargeSeconds > 0.0 && this.actionTarget == Target.Self;

        if (this.hold)
            intent.begin(NpcCastIntent.MODE_HOLD, this.ability, 0.0f, (float) this.maxChargeSeconds, this.forced, false);
        else if (this.chargeSeconds > 0.0)
            intent.begin(NpcCastIntent.MODE_TIMED, this.ability, (float) this.chargeSeconds, 0.0f, this.forced, waits);
        else
            intent.begin(NpcCastIntent.MODE_TAP, this.ability, 0.0f, 0.0f, this.forced, false);

        intent.move = this.move != null ? this.move : "";
        intent.state = this.state != null ? this.state : "";
        intent.bar = this.bar != null ? this.bar : "";
        intent.input = input();
        intent.slot = this.slot >= 0 ? this.slot : NpcCastIntent.AI_SLOT;
        intent.targetRef = evaluator.getPrimaryTarget();

        if (waits)
        {
            // Stay current; the intent system completes this when the hold ends. The engine timeout
            // never ticks for a Self-target action (see NpcAbilities.breakStalledSelfAction), so the
            // real lease is caeDeadlineSeconds. setTimeout is armed anyway in case the engine is fixed.
            intent.caeDeadlineSeconds = (float) this.chargeSeconds + NpcAbilities.CAE_DEADLINE_GRACE_SECONDS;
            intent.caeOrphaned = false;
            evaluator.setTimeout((float) this.chargeSeconds + 1.0f);
            return;
        }

        evaluator.completeCurrentAction(commandBuffer, true, true);
        evaluator.clearTimeout();
    }

    @Override
    public boolean isBasicAttackAllowed(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                                        @Nonnull CommandBuffer<EntityStore> commandBuffer,
                                        @Nonnull CombatActionEvaluator evaluator)
    {
        return false;
    }

    @Override
    public void setupNPC(@Nonnull Holder<EntityStore> holder)
    {
        super.setupNPC(holder);
        holder.ensureComponent(NpcCastIntent.getComponentType());
    }
}
