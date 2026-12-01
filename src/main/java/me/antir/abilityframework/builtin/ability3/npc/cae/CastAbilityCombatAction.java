package me.antir.abilityframework.builtin.ability3.npc.cae;

import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.CombatActionEvaluator;
import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.combatactions.CombatActionOption;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.validation.Validators;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.valuestore.ValueStore;
import me.antir.abilityframework.builtin.ability3.core.dispatch.Variants;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilities;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilityIntent;

import javax.annotation.Nonnull;

/**
 * CAE combat action {@code CastAbility}: casts a framework ability through the NPC's
 * ability components (same funnel as players, {@code Origin.AI}).
 *
 * <p>Charge shapes:
 * <ul>
 *   <li>Instant (default) — fire-and-forget; the evaluator moves on immediately.</li>
 *   <li>{@code ChargeSeconds > 0} with {@code Target: Self} — the NPC visibly winds up:
 *       the action STAYS current (the evaluator waits, no basic attacks) until the
 *       charge fires; a failure timeout of the charge time + 1s guards the wait.</li>
 *   <li>{@code ChargeSeconds > 0} with a hostile/friendly target — fire-and-forget
 *       timed charge (the evaluator keeps moving while it winds up).</li>
 *   <li>{@code Hold: true} — open-ended charge in the background until a
 *       {@code ReleaseAbility}/{@code StopAbility} action (or {@code MaxChargeSeconds}).</li>
 * </ul>
 * Pair with the {@code AbilityReady} condition so the evaluator only scores this when
 * the cast can actually start.
 *
 * <p><b>Move vs Slot.</b> {@code Move} pins one authored move forever; {@code Slot} presses
 * an input slot and casts whatever it resolves to at fire time. Use {@code Slot} for any
 * ability that rewrites its own slot — a domain field's Summon hands Use to Unsummon, so
 * a slot-pressing NPC opens on the first press and collapses on the next, while a
 * {@code Move: "Summon"} NPC can only ever re-open. Pair with {@code SlotResolvesTo} to score
 * the two halves of the toggle separately.
 */
public class CastAbilityCombatAction extends CombatActionOption
{
    @Nonnull
    public static final BuilderCodec<CastAbilityCombatAction> CODEC = BuilderCodec.builder(
            CastAbilityCombatAction.class, CastAbilityCombatAction::new, CombatActionOption.BASE_CODEC)
        .documentation("A combat action that casts a framework (AAF) ability: instant, charged for a fixed time, or held open-endedly.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (o, s) -> o.ability = s, o -> o.ability)
        .documentation("The framework ability id to cast.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("Move", Codec.STRING), (o, s) -> o.move = s, o -> o.move)
        .documentation("Authored move name to cast instead of the main timeline (requires the ability learned).")
        .add()
        .<String>append(new KeyedCodec<>("Slot", Codec.STRING), (o, s) -> o.slot = s, o -> o.slot)
        .documentation("PRESS this input slot (Use, Primary, ...) instead of naming a Move — the move is whatever "
                + "the slot resolves to at fire time, so an ability that swaps its own slot behaves as a toggle. "
                + "Wins over Move when both are set.")
        .add()
        .<String[]>append(new KeyedCodec<>("Variants", Codec.STRING_ARRAY), (o, v) -> o.variants = v, o -> o.variants)
        .documentation("Variant names this press should resolve under (\"Sneaking\", \"Sprinting\", ...) — the stand-in "
                + "for INPUTS a player would hold while pressing, which an evaluator has no keys for. Do NOT use it for "
                + "state-sourced variants (Flag:/Channeling:/Marked:): those describe something that is or is not true "
                + "of the NPC, and naming one here resolves the press as if it were while the state says otherwise. "
                + "Let the NPC earn those for real (cast the ability that sets the flag) and the press resolves right "
                + "with no Variants at all. Omit for an honest press on the NPC's own state.")
        .add()
        .<Double>append(new KeyedCodec<>("ChargeSeconds", Codec.DOUBLE), (o, d) -> o.chargeSeconds = d, o -> o.chargeSeconds)
        .documentation("Charge for this many seconds before firing (0 = instant).")
        .add()
        .<Boolean>append(new KeyedCodec<>("Hold", Codec.BOOLEAN), (o, b) -> o.hold = b, o -> o.hold)
        .documentation("Charge open-endedly until a ReleaseAbility/StopAbility action (or MaxChargeSeconds).")
        .add()
        .<Double>append(new KeyedCodec<>("MaxChargeSeconds", Codec.DOUBLE), (o, d) -> o.maxChargeSeconds = d, o -> o.maxChargeSeconds)
        .documentation("Hold mode: auto-release at this cap (0 = unlimited).")
        .add()
        .<Boolean>append(new KeyedCodec<>("Forced", Codec.BOOLEAN), (o, b) -> o.forced = b, o -> o.forced)
        .documentation("Skip the learned/unlock gate (item-bound cast semantics).")
        .add()
        .build();

    protected String ability;
    protected String move = "";
    protected String slot = "";
    protected String[] variants;
    protected double chargeSeconds;

    /** Names baked to bits on first use — Variants.bit is synchronized and interns, so do it once. */
    private transient int variantMask = -1;

    private int variantMask()
    {
        if (variantMask >= 0) return variantMask;
        int mask = 0;
        if (variants != null)
            for (String name : variants)
                if (name != null && !name.isEmpty()) mask |= Variants.bit(name);
        return variantMask = mask;
    }
    protected boolean hold;
    protected double maxChargeSeconds;
    protected boolean forced;

    @Override
    public void execute(int index, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                        @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull ExecutionSupport executionSupport,
                        @Nonnull CombatActionEvaluator evaluator, ValueStore valueStore)
    {
        Ref<EntityStore> ref = archetypeChunk.getReferenceTo(index);
        String moveName = move != null ? move : "";
        NpcAbilityIntent intent = commandBuffer.ensureAndGetComponent(ref, NpcAbilityIntent.getComponentType());
        if (hold)
        {
            intent.begin(NpcAbilityIntent.MODE_HOLD, ability, 0.0f, (float) maxChargeSeconds, forced, false);
            evaluator.completeCurrentAction(commandBuffer, true, true);
            evaluator.clearTimeout();
        }
        else if (chargeSeconds > 0.0)
        {
            if (this.actionTarget == Target.Self)
            {
                // Stay current: the evaluator waits out the windup; the intent system
                // completes this action when the charge fires.
                intent.begin(NpcAbilityIntent.MODE_TIMED, ability, (float) chargeSeconds, 0.0f, forced, true);
                // The safety net, kept on OUR side. setTimeout below is the engine's, and it is
                // dead for exactly this shape: EvaluatorTick returns as soon as it sees a
                // Self-target current action, before it ever calls hasTimedOut(dt), so that
                // timer is never decremented. Arm it anyway (harmless, and correct the day the
                // engine starts ticking it) but rely on the deadline the intent system counts
                // down itself. Scaled to the windup, so a long charge gets a long lease.
                intent.caeDeadlineSeconds = (float) chargeSeconds + NpcAbilities.CAE_DEADLINE_GRACE_SECONDS;
                intent.caeOrphaned = false;
                evaluator.setTimeout((float) chargeSeconds + 1.0f);
            }
            else
            {
                intent.begin(NpcAbilityIntent.MODE_TIMED, ability, (float) chargeSeconds, 0.0f, forced, false);
                evaluator.completeCurrentAction(commandBuffer, true, true);
                evaluator.clearTimeout();
            }
        }
        else
        {
            // Instant casts also route through the intent (fires next tick): the intent
            // system snaps the NPC's facing onto the target before the payload runs.
            intent.begin(NpcAbilityIntent.MODE_INSTANT, ability, 0.0f, 0.0f, forced, false);
            evaluator.completeCurrentAction(commandBuffer, true, true);
            evaluator.clearTimeout();
        }
        intent.moveName = moveName;
        intent.slotName = slot != null ? slot : "";
        intent.variantMask = variantMask();
        intent.targetRef = evaluator.getPrimaryTarget();
    }

    @Override
    public boolean isBasicAttackAllowed(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                                        @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CombatActionEvaluator evaluator)
    {
        return false;
    }

    @Override
    public void setupNPC(@Nonnull Holder<EntityStore> holder)
    {
        super.setupNPC(holder);
        holder.ensureComponent(NpcAbilityIntent.getComponentType());
    }
}
