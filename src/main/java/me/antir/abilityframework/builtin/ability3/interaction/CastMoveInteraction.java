package me.antir.abilityframework.builtin.ability3.interaction;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.debug.CastTrace;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.data.CastResult;

/**
 * The move-bar button (design: one ability, many moves): casts whatever MOVE currently
 * occupies the named slot of the caster's move bar for the selected ability — an item's
 * Primary/Secondary each author one of these and the selected technique decides what
 * those buttons do right now (defaults from the asset's Moves, overrides from
 * SetMoveSlot swaps, stale overrides self-heal).
 *
 * <pre>
 * { "Type": "CastMove", "Slot": "Primary" }
 * { "Type": "CastMove", "Slot": "Secondary" }
 * </pre>
 *
 * <p>Inherits the full {@link CastAbilityInteraction} plain flow as the fallback: when
 * the selected ability declares no Moves, this behaves exactly like CastAbility (charge,
 * hold, fork — everything), so move-bar buttons stay useful across every technique. A
 * moveless press on a move ability's unbound slot fails silently (a crosshair miss, not
 * an error).
 */
public class CastMoveInteraction extends CastAbilityInteraction
{
    /**
     * Shared field definitions (the engine's ABSTRACT_CODEC pattern) so the unified
     * {@code CastInput} subtype inherits Slot without re-declaring it.
     */
    public static final BuilderCodec<CastMoveInteraction> ABSTRACT_CODEC = BuilderCodec.abstractBuilder(
            CastMoveInteraction.class, CastAbilityInteraction.CODEC)
        .append(new KeyedCodec<>("Slot", Codec.STRING), (i, v) -> i.slot = v != null ? v : "", i -> i.slot)
        .documentation("Input slot this button dispatches (\"Primary\", \"Secondary\", ...); "
                + "empty = the slotless Focus press (plain CastAbility semantics).")
        .add()
        .append(new KeyedCodec<>("Bar", Codec.STRING), (i, v) -> i.bar = v != null ? v : "", i -> i.bar)
        .documentation("Bar name whose SELECTED (highlighted) ability supplies the move to dispatch, instead of "
                + "the active bar's selection — for a control bar read while a DIFFERENT bar is active (e.g. "
                + "Primary/Secondary drive a code-managed \"Combat\" bar while the active bar cycles stances). "
                + "Empty = the active-bar selection.")
        .add()
        .afterDecode(CastMoveInteraction::internOrdinal)
        .build();

    public static final BuilderCodec<CastMoveInteraction> CODEC =
        BuilderCodec.builder(CastMoveInteraction.class, CastMoveInteraction::new, ABSTRACT_CODEC).build();

    protected String slot = "";
    protected String bar = "";
    private int pressOrdinal = SlotRegistry.FOCUS;

    /**
     * The move to cast comes from the {@code Bar}-named bar's SELECTED ability when {@code Bar} is set
     * (bar-addressed dispatch), else the inherited active-bar selection / fixed ability. Only the ability
     * IDENTITY is bar-addressed here; {@link #tryMoveDispatch} then resolves and casts its MOVE at the
     * pressed slot exactly as normal (cooldowns, charge, combo binds all key off that ability's program).
     */
    @Override
    protected String resolveAbility(com.hypixel.hytale.component.CommandBuffer<EntityStore> commandBuffer,
                                    com.hypixel.hytale.component.Ref<EntityStore> caster)
    {
        if (bar.isEmpty()) return super.resolveAbility(commandBuffer, caster);
        AbilityLoadout loadout =
            commandBuffer.getComponent(caster, AbilityLoadout.getComponentType());
        return loadout != null ? loadout.selectedAbilityId(commandBuffer, caster, bar) : "";
    }

    private void internOrdinal()
    {
        pressOrdinal = slot.isEmpty() ? SlotRegistry.FOCUS
            : SlotRegistry.id(slot);
    }

    @Override
    protected int pressOrdinal()
    {
        return pressOrdinal;
    }

    @Override
    protected boolean tryMoveDispatch(boolean firstRun, float chargeValue, InteractionContext context, CommandBuffer<EntityStore> commandBuffer,
                                      Ref<EntityStore> caster, String abilityId)
    {
        if (slot.isEmpty()) return false; // slotless press — plain flow
        AbilityProgram program = AbilityDefinitions.programFor(commandBuffer, caster, abilityId);
        if (program == null || !program.hasMoves()) return false; // plain ability — parent flow

        Store<EntityStore> store = commandBuffer.getStore();
        int bookSlot = AbilityBooks.slotOf(commandBuffer, caster, abilityId);
        int move = AbilityActivator.resolveMoveAtOrdinal(store, commandBuffer, caster, program, bookSlot, pressOrdinal());
        if (firstRun && CastTrace.active())
            CastTrace.log(commandBuffer, caster,
                "press " + slot + " -> " + (move >= 0 ? abilityId + "/" + program.moves[move].name : "nothing castable"));
        if (move < 0)
        {
            // Nothing on this slot is castable in context (no orb to grab, crouch variant
            // not crouching, ...) — a miss, not an error; stay quiet.
            fail(context);
            return true;
        }

        if (firstRun)
        {
            CastResult gate = AbilityActivator.precheckMove(store, commandBuffer, caster, abilityId, move);
            if (gate != CastResult.OK)
            {
                // The move's own OnFail owns a GATE rejection's feedback when it authors one — the
                // press never reaches castMove, so this is the only place that handler can run.
                // Anything else (cooldown, not learned) never touched the program: generic line.
                boolean handled = (gate == CastResult.CANT_AFFORD || gate == CastResult.CONDITION_FAILED)
                    && AbilityActivator.runMoveFailHandler(store, commandBuffer, caster, abilityId, move);
                if (!handled && reportGateFailure(gate))
                    feedback(commandBuffer, caster, "Cannot use " + program.moves[move].name + ": " + describeMove(gate, store, caster, abilityId, move));
                fail(context);
                return true;
            }
        }

        // A move with NO root Chargeable is INSTANT: fire it on the PRESS (firstRun), never on
        // release. The move's own lack of a charge window defines this — so a non-charge move
        // sharing a slot with a chargeable one (e.g. the Use key: pull_orb Focus CHARGES, but
        // rt_grab's Grab is a quick press) activates immediately regardless of hold, and the client's
        // charge grace can't swallow a fast tap. Chargeable moves fall through to the hold flow below.
        if (firstRun && program.moves[move].chargeMaxSeconds == null)
        {
            CastResult result = AbilityActivator.castMove(store, commandBuffer, caster, abilityId, move, null,
                pressOrdinal, -1.0f);
            if (result != CastResult.OK && result != CastResult.QUEUED && reportGateFailure(result))
                feedback(commandBuffer, caster, "Cannot use " + program.moves[move].name + ": " + describeMove(result, store, caster, abilityId, move));
            fail(context); // end the interaction so it neither lingers as a charge bar nor re-casts on release
            return true;
        }

        // THE HOLD. A chargeable move opens its cast on the PRESS, through Door.HELD — the door
        // that arms the move's CHARGE segment. From there the cast ticks itself: tiers fire, the
        // readout is fed, and CastAtFull completes the segment on its own. The interaction's whole
        // remaining job is to say when the button came up and whether that was a release or a drop.
        if (firstRun)
        {
            CastResult result = AbilityActivator.castMove(store, commandBuffer, caster, abilityId, move, null,
                pressOrdinal, -1.0f, AbilityActivator.Door.HELD);
            if (result != CastResult.OK && result != CastResult.QUEUED && reportGateFailure(result))
            {
                feedback(commandBuffer, caster, "Cannot use " + program.moves[move].name + ": " + describeMove(result, store, caster, abilityId, move));
                fail(context);
            }
            return true;
        }
        // Still held: nothing to do. The charge segment is being pulsed by the cast tick system,
        // which is the point — the hold no longer needs an interaction to drive it.
        if (chargeValue == -1.0f) return true;

        // The press is OVER, one way or another. A CANCEL (chargeValue -2, or a client-failed
        // state: item swap, death, a still-armed CancelOnOtherClick) INTERRUPTS the hold, so it
        // commits nothing; only a real release completes it into the payload. An auto-fire that
        // already completed the segment leaves nothing to find, and both calls no-op.
        if (chargeValue >= 0.0f && context.getState().state == InteractionState.Finished)
            AbilityActivator.releaseCharge(store, commandBuffer, caster, pressOrdinal);
        else AbilityActivator.cancelCharge(store, commandBuffer, caster, pressOrdinal);
        return true;
    }

    private static String describeMove(CastResult result, Store<EntityStore> store, Ref<EntityStore> caster,
                                       String abilityId, int move)
    {
        if (result == CastResult.ON_COOLDOWN)
        {
            World world = store.getExternalData().getWorld();
            float remaining = AbilityBooks.moveCooldownRemaining(store, caster, abilityId, move, world.getTick())
                / (float) world.getTps();
            if (remaining > 0.0f) return String.format("on cooldown (%.1fs)", remaining);
        }
        return switch (result)
        {
            case NOT_LEARNED -> "not learned";
            case DISABLED -> "disabled";
            case LOCKED -> "not unlocked yet";
            case BUSY -> "another cast is in progress";
            case ON_COOLDOWN -> "on cooldown";
            case CANT_AFFORD -> "can't afford the cost";
            case CONDITION_FAILED -> "requirements not met";
            case NOT_CHARGED -> "not charged long enough";
            default -> result.toString();
        };
    }
}
