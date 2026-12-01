package me.antir.abilityframework.builtin.ability3.interaction;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.ChargingInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.floats.Float2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.cast.CastQueries;
import me.antir.abilityframework.builtin.ability3.core.dispatch.InputArm;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastRequestEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityHoldEvent;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;

import javax.annotation.Nonnull;
import java.util.Objects;

/**
 * THE cast interaction (design doc 10/12), riding the engine's ChargingInteraction.
 * With an {@code "Ability"} the item casts that one ability, skipping the loadout —
 * an ability-bound item (a fire staff) reuses this type and just names its ability. A
 * fixed ability is FORCED: it bypasses the learned/unlock gate so a weapon's Primary
 * fires for any wielder (costs/conditions/cooldown still apply; an unlearned forced cast
 * runs slotless — see {@link AbilityActivator#activate}). Without an {@code "Ability"} it
 * casts whatever sits in the caster's active {@link AbilityLoadout} slot — the Ability
 * Focus pipeline — and stays gated on the learned/unlock state.
 *
 * <p>A quick click releases almost immediately (instant cast), holding charges — the
 * held seconds travel with the cast request so Charge-phase abilities can scale on
 * them. A pure hold ability (a Duration-0 Channel) is auto-detected and driven through
 * the Hold door instead: press activates, release ends the channel.
 *
 * <p>Charging is GATED AT PRESS: an ability the caster cannot use right now (not
 * learned, on cooldown, can't afford, conditions failed...) fails the interaction
 * immediately with feedback instead of letting a dead cast wind up. The engine charge
 * bar stays hidden unless the asset opts in with {@code "DisplayProgress": true}.
 *
 * <pre>
 * // loadout-driven (Ability Focus):
 * { "Type": "CastAbility", "MaxChargeSeconds": 3.0 }
 * // ability-bound item, charge bar shown:
 * { "Type": "CastAbility", "Ability": "fireburst",
 *   "MaxChargeSeconds": 2.0, "DisplayProgress": true }
 * </pre>
 */
public class CastAbilityInteraction extends ChargingInteraction
{
    public static final BuilderCodec<CastAbilityInteraction> CODEC = BuilderCodec.builder(CastAbilityInteraction.class, CastAbilityInteraction::new, ChargingInteraction.CODEC)
        .append(new KeyedCodec<>("Ability", Codec.STRING), (i, v) -> i.ability = v != null ? v : "", i -> i.ability)
        .documentation("Fixed ability to cast; omit to cast the caster's active loadout selection.").add()
        .append(new KeyedCodec<>("MaxChargeSeconds", Codec.FLOAT), (i, v) -> i.maxChargeSeconds = v, i -> i.maxChargeSeconds)
        .documentation("Charge ceiling fed to Charge-phase scaling (the client may keep holding past it).").add()
        .afterDecode(CastAbilityInteraction::installChargeCeiling)
        .build();

    /** Client bar ceiling used when charging is always-on but no MaxChargeSeconds was authored. */
    private static final float DEFAULT_CHARGE_CEILING = 3.0f;

    private String ability = "";
    private float maxChargeSeconds = 3.0f;

    public CastAbilityInteraction()
    {
        // The engine defaults the charge bar ON; assets opt back in via "DisplayProgress".
        displayProgress = false;
        // The engine also defaults CancelOnOtherClick ON, which is wrong for an ability kit: clicking
        // ANY other input drops a hold in flight, and the release the client then sends is a CANCEL
        // (chargeValue -2 / clientState Failed), which no release path here acts on — so the move body
        // that would have torn the hold down never runs and whatever the hold started (a reel channel,
        // a chant) is stranded until its own dead-man expires. Every native interaction that WANTS a
        // second button pressed mid-hold turns this off the same way (guard->bash Wield, rifle ADS:
        // "CancelOnOtherClick is false so firing (Primary) does not drop the aim"), and holding one
        // ability button while pressing another is the norm here, not the exception. Pacing stays with
        // the ability layer (per-move cooldowns, charge pools, lanes); assets may still opt back in.
        cancelOnOtherClick = false;
    }

    /**
     * Whether this interaction ENABLES holding regardless of {@code MaxChargeSeconds} — so authors
     * never set it and the resolved ability/move's own {@code Chargeable}/{@code Channel} is the single
     * source of truth. TRUE for every cast interaction: a chargeable ability charges, a channeled one
     * channels, and one that is NEITHER fires INSTANTLY on press (see {@link #isInstant} / the move
     * quick-press in CastMoveInteraction) — so STO sword skills work untouched and charged/channeled
     * variants can be added later with no interaction change. {@code MaxChargeSeconds} survives only as
     * an optional client-bar ceiling hint. A subtype could override to false for a no-charge control.
     */
    protected boolean chargingAlwaysAvailable()
    {
        return true;
    }

    /**
     * The CLIENT only holds/charges when it receives charge thresholds ({@code
     * chargedNext}); the server-only {@code highestChargeValue} never reaches it, so
     * without a {@code Next} entry every click finishes instantly. When the author gave
     * no thresholds, synthesize one at the ceiling pointing at the bundled no-op — the
     * cast itself happens in {@link #tick0} on release, the branch carries nothing.
     *
     * <p>{@code MaxChargeSeconds} is now OPTIONAL: when {@link #chargingAlwaysAvailable()} a ceiling
     * is always synthesized (falling back to {@link #DEFAULT_CHARGE_CEILING} when unset), so a
     * chargeable move charges and the chant fires without the interaction restating the window. The
     * ceiling is only the client bar's visual max — the hold runs indefinitely past it and the server
     * gates/scales against the move's real MaxSeconds on release.
     */
    private void installChargeCeiling()
    {
        if (next == null || next.isEmpty())
        {
            if (maxChargeSeconds <= 0.0f && !chargingAlwaysAvailable()) return;
            float ceiling = maxChargeSeconds > 0.0f ? maxChargeSeconds : DEFAULT_CHARGE_CEILING;
            next = new Float2ObjectOpenHashMap<>();
            next.put(ceiling, NoopInteraction.ASSET_ID);
            sortedKeys = new float[] {ceiling};
            highestChargeValue = ceiling;
            // One interaction serves charge casts AND hold abilities: which one is decided
            // at press time, so the client must be allowed to keep holding past the ceiling
            // (the activation funnel clamps charge scaling itself).
            allowIndefiniteHold = true;
        }
        // Authored Next keeps the engine's own hold policy: without AllowIndefiniteHold the
        // client COMPLETES the chain at the highest threshold and a still-held button
        // restarts it — the consumable loop, i.e. one full charge bar per cycle
        // (loop-charging buttons like pull_orb's Focus ride this).
    }

    @Override
    protected void tick0(boolean firstRun, float time, @Nonnull InteractionType type, @Nonnull InteractionContext context, @Nonnull CooldownHandler cooldownHandler)
    {
        // chargeValue: -1 = still holding, -2 = canceled, >= 0 = released after that many seconds.
        float chargeValue = Objects.requireNonNull(context.getClientState()).chargeValue;
        super.tick0(firstRun, time, type, context, cooldownHandler);

        Ref<EntityStore> caster = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (!caster.isValid() || commandBuffer == null) return;

        // The press has to be a real one. A key that was already DOWN when its binding changed (item
        // swap, an Interactions override going in) starts this chain by itself — the client has just
        // been handed a binding it did not have, and RequireNewClick only guards a repeat of the SAME
        // root. InputArm holds that input disarmed until the press is provably over.
        if (InputArm.blocked(context, commandBuffer, caster, type))
        {
            fail(context);
            return;
        }

        String abilityId = resolveAbility(commandBuffer, caster);
        if (abilityId.isEmpty())
        {
            String message = firstRun ? emptySelectionMessage() : null;
            if (message != null) feedback(commandBuffer, caster, message);
            fail(context);
            return;
        }

        // Multi-move abilities dispatch through the move bar instead of the phase timeline
        // (see CastMoveInteraction); for everything else this is a no-op and the plain
        // cast flow below runs unchanged.
        if (tryMoveDispatch(firstRun, chargeValue, context, commandBuffer, caster, abilityId)) return;

        boolean hold = isHoldAbility(commandBuffer, caster, abilityId);
        boolean forced = forced();
        // Gate at press — and, for charge casts, every held tick (something may run dry
        // mid-wind-up). Hold abilities only gate at press: once active their own channel
        // IS the caster's active cast, so a re-gate would trip BUSY on itself.
        if (firstRun || (!hold && chargeValue == -1.0f))
        {
            CastResult gate = AbilityActivator.precheck(commandBuffer.getStore(), commandBuffer, caster, abilityId,
                    hold ? AbilityActivator.Door.HELD : AbilityActivator.Door.MANUAL, forced);

            if (gate != CastResult.OK)
            {
                // BUSY on a channel that declares a Fork = the native Wielding Forks.Primary:
                // pressing an attack button while guarding performs the bash, channel intact.
                if (gate == CastResult.BUSY && tryChannelFork(commandBuffer, caster))
                {
                    fail(context);
                    return;
                }
                if (reportGateFailure(gate))
                    feedback(commandBuffer, caster, "Cannot use " + abilityId + ": " + describe(gate, commandBuffer, caster, abilityId));
                fail(context);
                return;
            }
        }

        if (hold)
        {
            if (firstRun) commandBuffer.invoke(caster, new AbilityHoldEvent(abilityId, true, 0.0f, forced));
            if (chargeValue == -2.0f || (chargeValue >= 0.0f && context.getState().state == InteractionState.Finished))
                commandBuffer.invoke(caster, new AbilityHoldEvent(abilityId, false, Math.max(0.0f, chargeValue), forced));
            return;
        }

        // Not a hold ability. If it is neither chargeable NOR channeled, it is INSTANT (an STO sword
        // skill): fire on PRESS so it matches the move quick-press, needs no MaxChargeSeconds, and a
        // fast tap can't be dropped by the ~0.25s charge grace. Chargeable/channeled abilities fall
        // through and fire on release (charge scaled by held time) exactly as before.
        if (firstRun && isInstant(commandBuffer, caster, abilityId))
        {
            AbilityApi.requestCast(commandBuffer, caster, abilityId, AbilityCastRequestEvent.Origin.PLAYER,
                -1.0f, forced, pressOrdinal());
            fail(context);
            return;
        }

        if (chargeValue >= 0.0f && context.getState().state == InteractionState.Finished)
        {
            AbilityApi.requestCast(commandBuffer, caster, abilityId, AbilityCastRequestEvent.Origin.PLAYER,
                chargeValue, forced, pressOrdinal());
        }
    }

    /**
     * The ENGINE charge tick alone, without the cast flow above it — the seam for a subtype that
     * owns {@link #tick0} and only sometimes wants to be a cast at all.
     *
     * <p>It exists because Java cannot reach {@code super.super}: a subtype that overrides
     * {@code tick0} and branches (cast this press vs. do something else entirely) still has to run
     * {@link ChargingInteraction}'s bookkeeping — hold/release state, forks, the charge-value jump —
     * on EVERY branch, and calling {@code super.tick0} would drag the whole cast flow with it. See
     * ArcaneContent's PickWheel, whose Pick key casts a bound move when one is selected and cycles
     * the loadout bar when none is.
     */
    protected final void chargeTick(boolean firstRun, float time, @Nonnull InteractionType type,
                                    @Nonnull InteractionContext context, @Nonnull CooldownHandler cooldownHandler)
    {
        super.tick0(firstRun, time, type, context, cooldownHandler);
    }

    /**
     * The input-slot ordinal this interaction represents (moves-runners-dispatch 6.4) —
     * combo next-hints key off it. The plain cast is the slotless Focus press; subtypes
     * with a real slot (CastMove's Primary/Secondary, CastAbilityAtSlot's loadout keys)
     * intern theirs at decode.
     */
    protected int pressOrdinal()
    {
        return SlotRegistry.FOCUS;
    }

    /**
     * Subtype hook: handle the resolved ability as a MOVE-BAR dispatch and return true to
     * consume the tick, or return false to fall through to the plain cast flow. The base
     * never dispatches moves (a bare CastAbility keeps its one-ability semantics).
     */
    protected boolean tryMoveDispatch(boolean firstRun, float chargeValue, InteractionContext context,
                                      CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                      String abilityId)
    {
        return false;
    }

    /**
     * Whether this cast bypasses the learned/unlock gate: true when the asset names a
     * fixed {@code Ability} (an item-bound cast — a weapon's Primary fires its strike for
     * any wielder). The loadout-driven cast (no fixed ability) stays gated, and the
     * slot-cast subtype ({@link CastAbilityAtSlotInteraction}) leaves {@code ability}
     * empty so it inherits {@code false} — it requires the ability to be slotted/learned.
     */
    protected boolean forced()
    {
        return !ability.isEmpty();
    }

    /**
     * The JSON-fixed ability when present, the loadout's active selection otherwise.
     * Protected so a subtype can resolve from somewhere else (see
     * {@link CastAbilityAtSlotInteraction}, which casts a fixed loadout slot index).
     */
    protected String resolveAbility(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster)
    {
        if (!ability.isEmpty()) return ability;
        AbilityLoadout loadout = commandBuffer.getComponent(caster, AbilityLoadout.getComponentType());
        return loadout != null ? loadout.selectedAbilityId(commandBuffer, caster) : "";
    }

    /**
     * Whether a failed press-time gate should print its chat feedback. Subtypes quiet the
     * noisy outcomes — a combo button clicked during its own recovery returns BUSY on
     * every click, and spamming "another cast is in progress" at a player mid-swing reads
     * as an error when it is just pacing (see {@link CastAbilityAtSlotInteraction}).
     */
    protected boolean reportGateFailure(CastResult result)
    {
        return true;
    }

    /**
     * The chat line shown (once, on press) when nothing resolves to cast; return null to
     * fail silently. The loadout-focus cast nudges the player toward slotting something;
     * a fixed-slot cast (see {@link CastAbilityAtSlotInteraction}) overrides this to stay
     * quiet — an empty weapon-ability button should just do nothing.
     */
    protected String emptySelectionMessage()
    {
        return "No ability selected (cycle the focus or /aaf slot set <slot> <ability>)";
    }

    /**
     * If the caster's BUSY comes from a live CHANNEL runner whose program declares a
     * {@code Fork}, fire the fork as a one-shot beside it (see
     * {@link AbilityActivator#activateFork}) and report handled. Any manual cast button
     * forks — matching the native guard where only the wielded interaction owns the
     * inputs. Forks run forced (item-kit moves). Legacy alias: new content authors the
     * bash as a plain one-shot instead — one-shots run beside channels by design.
     */
    private static boolean tryChannelFork(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster)
    {
        if (!CastQueries.isChanneling(commandBuffer, caster)) return false;
        CastState casts = commandBuffer.getComponent(caster, CastState.getComponentType());
        for (int i = 0; casts != null && i < casts.count(); i++)
        {
            Cast cast = casts.at(i);
            if (cast.isEnding() || cast.program == null || cast.program.channelFork.isEmpty()) continue;
            if (!cast.isChanneling()) continue;
            AbilityActivator.activateFork(commandBuffer.getStore(), commandBuffer, caster, cast.program.channelFork, true);
            return true;
        }
        Runners comp = commandBuffer.getComponent(caster, Runners.getComponentType());
        for (int i = 0; comp != null && i < comp.count(); i++)
        {
            Runner runner = comp.at(i);
            if (runner.isEnding() || runner.program == null || runner.program.channelFork.isEmpty()) continue;
            if (runner.kind != Runner.KIND_CHANNEL) continue;
            AbilityActivator.activateFork(commandBuffer.getStore(), commandBuffer, caster, runner.program.channelFork, true);
            return true;
        }
        return false;
    }

    /** A Duration-0 root Channeled is the "active while held" shape (see AbilityHoldSystem). */
    private static boolean isHoldAbility(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, String abilityId)
    {
        AbilityProgram program = AbilityDefinitions.programFor(access, caster, abilityId);
        if (program == null || program.timeline.length == 0) return false;
        AbilityProgram.ChannelSpec channel = program.timeline[0].channel;
        return channel != null && channel.durationSeconds.get(1) <= 0.0f;
    }

    /**
     * An ability whose timeline is neither charge- nor channel-driven — nothing to hold for, so it
     * fires the instant it is pressed (STO sword skills). A chargeable ({@code chargeMaxSeconds}) or
     * channeled ({@code channel}) timeline is NOT instant and rides the hold/charge flow.
     */
    private static boolean isInstant(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, String abilityId)
    {
        AbilityProgram program = AbilityDefinitions.programFor(access, caster, abilityId);
        if (program == null || program.timeline.length == 0) return true;
        AbilityProgram.Move main = program.timeline[0];
        return main.chargeMaxSeconds == null && main.channel == null;
    }

    /** Server-side cancel: ends the chain through the engine's failed branch. */
    protected void fail(InteractionContext context)
    {
        context.getState().state = InteractionState.Failed;
        if (context.hasLabels()) context.jump(context.getLabel(next != null ? next.size() : 0));
    }

    protected static void feedback(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, String text)
    {
        PlayerRef player = commandBuffer.getComponent(caster, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw(text));
    }

    private static String describe(CastResult result, CommandBuffer<EntityStore> commandBuffer,
                                   Ref<EntityStore> caster, String abilityId)
    {
        return switch (result)
        {
            case NOT_LEARNED -> "not learned";
            case PASSIVE -> "passive — it triggers on its own";
            case DISABLED -> "disabled";
            case LOCKED -> "not unlocked yet";
            case BUSY -> "another cast is in progress";
            case ON_COOLDOWN -> "on cooldown" + cooldownSuffix(commandBuffer, caster, abilityId);
            case CANT_AFFORD -> "can't afford the cost";
            case CONDITION_FAILED -> "requirements not met";
            case NOT_CHARGED -> "not charged long enough";
            default -> result.toString();
        };
    }

    private static String cooldownSuffix(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, String abilityId)
    {
        if (AbilityBooks.chargesUsed(commandBuffer, caster, abilityId) == 0) return "";
        Store<EntityStore> store = commandBuffer.getStore();
        World world = store.getExternalData().getWorld();
        float remaining = (AbilityBooks.nextChargeTick(commandBuffer, caster, abilityId) - world.getTick()) / (float) world.getTps();
        return remaining > 0.0f ? String.format(" (%.1fs)", remaining) : "";
    }
}
