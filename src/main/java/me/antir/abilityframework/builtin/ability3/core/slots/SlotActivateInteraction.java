package me.antir.abilityframework.builtin.ability3.core.slots;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.CommandBuffer;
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
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.core.TriggerDispatch;
import me.antir.abilityframework.builtin.ability3.core.dispatch.InputArm;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.core.triggers.OnSlotTapTrigger;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastRequestEvent;
import me.antir.abilityframework.builtin.ability3.interaction.NoopInteraction;

/**
 * The prototype slot button (a held item's Ability1/2/3/Use), a select-toggle + hold-to-charge control
 * riding the engine's ChargingInteraction:
 *
 * <ul>
 *   <li><b>Tap</b> (quick click, held &lt; {@code TapSeconds}) — toggles SELECTION of this loadout slot:
 *       selects it if another/none is selected (arming the highlighted ability so Primary/Secondary drive
 *       its moves), or de-selects it when it was already the selection. <b>Exception:</b> a single-slot
 *       ability — a plain ability, or one whose moves all bind to ONE input slot (even with sneak/in-air
 *       variants) — whose entry move is a plain instant activation has nothing to select for, so a tap
 *       FIRES that move directly and leaves the bar unselected — a simple quick press. A single-slot entry
 *       declaring a root Chargeable with {@code CastAtFull} is tap-castable too (the tap casts with the short
 *       held charge; its hold auto-fires at MaxSeconds). Only an ability that binds moves to two-or-more
 *       DIFFERENT slots (Pull_Orb's Focus/Primary/Secondary) keeps the toggle, as do other
 *       chargeable/channeled entries (so a hold can charge them).</li>
 *   <li><b>Hold</b> (held &ge; {@code TapSeconds}) — selects this slot first if it wasn't, then charges +
 *       casts its entry move (the ability's {@code Focus}-slot move) with the held charge on release.</li>
 * </ul>
 *
 * <p>Resolves the slot's ability directly by {@code LoadoutSlot} of the active bar (which
 * {@link SlotHeldSystem} keeps aligned to the held item), independent of the current highlight — so a tap
 * can toggle selection even for an ability that is on cooldown.
 *
 * <p><b>Tap sequences.</b> Taps are additionally counted into a sequence ({@code TapWindowSeconds}),
 * so an ability declaring an {@code OnSlotTap} door can be armed by double-tapping its button — see
 * {@link OnSlotTapTrigger}. An ability with no tap
 * door takes a path identical to a plain slot button and tracks nothing.
 *
 * <pre>
 * { "Type": "SlotActivate", "LoadoutSlot": 0, "MaxChargeSeconds": 1.5 }
 * { "Type": "SlotActivate", "LoadoutSlot": 0, "MaxChargeSeconds": 4.5, "TapWindowSeconds": 0.4 }
 * </pre>
 */
public class SlotActivateInteraction extends ChargingInteraction
{
    public static final BuilderCodec<SlotActivateInteraction> CODEC = BuilderCodec.builder(
            SlotActivateInteraction.class, SlotActivateInteraction::new, ChargingInteraction.CODEC)
        .append(new KeyedCodec<>("LoadoutSlot", Codec.SHORT), (i, v) -> i.loadoutSlot = v != null ? v : 0, i -> i.loadoutSlot)
        .documentation("Active-bar loadout slot (0-3) this button selects/charges (Ability1..3 = 0-2, Use = 3).").add()
        .append(new KeyedCodec<>("MaxChargeSeconds", Codec.FLOAT), (i, v) -> i.maxChargeSeconds = v != null ? v : 1.5f, i -> i.maxChargeSeconds)
        .documentation("Charge ceiling fed to the entry move's charge scaling (client may keep holding past it).").add()
        .append(new KeyedCodec<>("TapSeconds", Codec.FLOAT), (i, v) -> i.tapSeconds = v != null ? v : 0.2f, i -> i.tapSeconds)
        .documentation("Held-time threshold below which a press counts as a tap (select toggle) rather than a hold (charge).").add()
        .append(new KeyedCodec<>("TapWindowSeconds", Codec.FLOAT),
            (i, v) -> i.tapWindowSeconds = v != null && v > 0.0f ? v : 0.4f, i -> i.tapWindowSeconds)
        .documentation("Maximum gap between consecutive taps for them to count as one sequence (default 0.4s). "
                + "A longer gap starts a fresh sequence. NOTE: the button's root interaction must author "
                + "\"Cooldown\": { \"Cooldown\": 0.0 } — an unauthored cooldown falls back to the engine's 0.35s "
                + "per-input default, which would swallow the second tap before it ever arrives.").add()
        .<Integer>append(new KeyedCodec<>("MaxTapSequence", Codec.INTEGER),
            (i, v) -> i.maxTapSequence = v != null && v > 0 ? v : 2, i -> i.maxTapSequence)
        .documentation("Longest tap sequence any door on this button can want (default 2). On reaching it the "
                + "sequence restarts, so tapping faster than intended re-arms instead of running the count past "
                + "every authored Taps value. Raise it if an ability authors a Taps:3 door.").add()
        .append(new KeyedCodec<>("SuppressDeselect", Codec.BOOLEAN),
            (i, v) -> i.suppressDeselect = v == null || v, i -> i.suppressDeselect)
        .documentation("While an ability declares an OnSlotTap door, withhold the DESELECT half of a tap when it "
                + "would tear down an in-flight cast on another input (default true). Set false to LET IT FLICKER: "
                + "the first tap of a sequence deselects and the second reselects — a visible blink and a real "
                + "OnDeselect/OnSelect cycle, but zero change to selection semantics.").add()
        .afterDecode(SlotActivateInteraction::installChargeCeiling)
        .build();

    private short loadoutSlot;
    private float maxChargeSeconds = 1.5f;
    private float tapSeconds = 0.2f;
    private float tapWindowSeconds = 0.4f;
    private int maxTapSequence = 2;
    private boolean suppressDeselect = true;

    /** These buttons all act as the ability's USE input, so they resolve/charge/cast its Use-slot move. */
    private static final int USE_ORDINAL = SlotRegistry.id("Use");

    public SlotActivateInteraction()
    {
        // NO native charge bar. It is the engine's own generic fill, it knows nothing about what the
        // hold is actually doing, and it cannot be told to stop — so it kept drawing a confident
        // charge-up for presses the gate had already refused. A host mod that wants a charge shown
        // draws its own off the charge feed (ChargeObserver), which does know. Re-enable per-button
        // with "DisplayProgress": true if the engine bar is genuinely what you want.
        displayProgress = false;
        // See CastAbilityInteraction: the engine's CancelOnOtherClick default would let a Primary
        // click drop a slot-button hold, and the resulting cancel reaches no release path — a chant
        // held on Use would die silently the moment the player clicked anything else.
        cancelOnOtherClick = false;
    }

    /**
     * See CastAbilityInteraction#installChargeCeiling — a Next threshold is what makes the client
     * hold/charge. Always synthesized here (MaxChargeSeconds is only an optional bar ceiling), since
     * a slot button charges the ability's Use-slot move whose own Chargeable times the real window.
     */
    private void installChargeCeiling()
    {
        if (next == null || next.isEmpty())
        {
            float ceiling = maxChargeSeconds > 0.0f ? maxChargeSeconds : 3.0f;
            next = new Float2ObjectOpenHashMap<>();
            next.put(ceiling, NoopInteraction.ASSET_ID);
            sortedKeys = new float[] {ceiling};
            highestChargeValue = ceiling;
        }
        allowIndefiniteHold = true;
    }

    @Override
    protected void tick0(boolean firstRun, float time, InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        // chargeValue: -1 = still holding, -2 = canceled, >= 0 = released after that many seconds.
        float chargeValue = context.getClientState() != null ? context.getClientState().chargeValue : -1.0f;
        super.tick0(firstRun, time, type, context, cooldownHandler);

        Ref<EntityStore> caster = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (caster == null || !caster.isValid() || commandBuffer == null) return;

        // See CastAbilityInteraction: a button already held when its binding changed starts this chain
        // on its own, so the latch has to clear before the press counts.
        if (InputArm.blocked(context, commandBuffer, caster, type))
        {
            context.getState().state = InteractionState.Failed;
            return;
        }

        AbilityLoadout loadout = commandBuffer.getComponent(caster, AbilityLoadout.getComponentType());
        if (loadout == null) return;


        String abilityId = loadout.abilityIdAtSlot(commandBuffer, caster, loadoutSlot);
        if (abilityId.isEmpty()) return; // empty slot — nothing to select or charge

        Store<EntityStore> store = commandBuffer.getStore();
        AbilityProgram program = AbilityDefinitions.programFor(commandBuffer, caster, abilityId);
        if (program == null) return; // unknown / hot-reloaded away — nothing to select or charge

        // The input slot this button drives for the resolved ability: its sole bind slot when the ability
        // is single-slot (a Primary-only kit, even one with sneak/in-air variants), else its Use slot.
        // Read against the slot's CURRENT state, so an ability that is single-slot in one mode and
        // multi-slot in another gets the button meaning its live move set implies.
        int entry = entryOrdinal(program, stateBitOf(commandBuffer, caster, program));

        // WHILE HELD: drive the entry move's charge LIVE so its OnTier chant fires as each threshold is
        // crossed. SlotActivate was otherwise release-only — that is exactly why the chant never showed
        // (like the old CastSlot 0.7s cap). Re-checked each tick against precheckMove so nothing chants
        // while the move is on cooldown (a not-continue before any actions run).
        if (chargeValue == -1.0f)
        {
            if (program.hasMoves())
            {
                int bookSlot = AbilityBooks.slotOf(commandBuffer, caster, abilityId);
                int move = AbilityActivator.resolveMoveAtOrdinal(store, commandBuffer, caster, program, bookSlot, entry);
                CastResult gate = move >= 0
                    ? AbilityActivator.precheckMove(store, commandBuffer, caster, abilityId, move)
                    : CastResult.UNKNOWN_ABILITY;

                // HELD CHANNEL: a Duration-0 channel is the press/release door, so it has to OPEN on
                // the press through Door.HELD — that is the only door that sets FLAG_HELD, and without
                // it TimelineDriver.enterChannel refuses an endless channel outright and the cast falls
                // straight through to its payload. Casting it on RELEASE like an ordinary move (through
                // Door.MANUAL) therefore ran OnStart/OnTick/OnEnd not at all and reported nothing —
                // silent, because the move itself had not failed. There is no charge window to tick
                // either, so this returns rather than falling into the charge path below.
                if (move >= 0 && declaresHeldChannel(program, commandBuffer, caster, abilityId, move))
                {
                    if (!firstRun) return; // already open — later ticks of the same press do nothing
                    if (gate == CastResult.OK)
                        AbilityActivator.castMove(store, commandBuffer, caster, abilityId, move, null,
                                entry, -1.0f, AbilityActivator.Door.HELD);
                    else if (gate != CastResult.BUSY && gate != CastResult.QUEUED)
                    {
                        // Same refusal as pressCastsEntry below: this press can only channel, so a gate
                        // it cannot pass is worth saying out loud instead of holding a dead button.
                        feedback(commandBuffer, caster, "Cannot use " + program.moves[move].name + ": " + gate);
                        fail(context);
                    }
                    return;
                }

                // THE HOLD opens the move's cast on the PRESS, through Door.HELD — the door that
                // arms its CHARGE segment. The cast then ticks itself (tiers, readout, CastAtFull),
                // so later ticks of the same press do nothing here. The cooldown is DEFERRED to the
                // moment that segment completes, which is what keeps a press that turns out to be
                // a select — see the tap branch below — from spending anything.
                //
                // An OPEN gate returns OUTRIGHT rather than falling through to the refusal below.
                // This used to be a single `if (gate == OK && firstRun && charge != null) … else if (…)`
                // chain, and the else-if therefore caught far more than a bad gate: every LATER tick of
                // a perfectly good hold missed the first arm (firstRun is false by then) and landed in
                // the refusal, which printed the nonsense "Cannot use Chant: OK" and then fail()ed the
                // interaction. Killing the interaction is what made the charge run away — the segment
                // armed above ticks ITSELF, so with no interaction left to report the button coming up,
                // nothing ever called releaseCharge/cancelCharge and it charged forever.
                if (gate == CastResult.OK)
                {
                    if (firstRun && program.moves[move].charge != null)
                        AbilityActivator.castMove(store, commandBuffer, caster, abilityId, move, null,
                            entry, -1.0f, AbilityActivator.Door.HELD);
                    return;
                }
                // REFUSE THE PRESS: a gate this press could never pass ends the interaction instead of
                // letting the player charge a hold that is doomed to fizzle on release.
                //
                // WHEN it is refused depends on what the button means. A button that can only CAST — a
                // single-slot ability whose tap fires the entry move — is refused on the PRESS, since
                // nothing else was going to happen. A button that also SELECTS is refused only once the
                // press has outlived {@link #tapSeconds} and become a HOLD: a tap must still be able to
                // arm Pull_Orb while its Focus is unaffordable, and the tap-sequence doors (double-tap
                // to arm Maximum) fire from the RELEASE, so killing the press outright would take them
                // with it. Past the tap window there is no tap left to protect and the hold is charging
                // toward nothing, which is exactly the case that used to run a full chant and fizzle.
                //
                // `time` is elapsed seconds (the engine compares it against charge thresholds), so this
                // trips exactly once — the interaction ends on the tick it fires. A gate that lapses
                // MID-hold trips it too, which is the wanted behaviour: a chant whose cost drained away
                // should stop, not carry on to a release that cannot pay.
                if (move >= 0 && gate != CastResult.BUSY && gate != CastResult.QUEUED
                    && (pressCastsEntry(store, commandBuffer, caster, program, entry) ? firstRun : time >= tapSeconds))
                {
                    // A gate that lapsed MID-hold leaves the segment this press already armed still
                    // running, and the fail() below takes away the only thing that would have closed
                    // it — so tear it down here. A no-op on a first-tick refusal, which armed nothing.
                    AbilityActivator.cancelCharge(store, commandBuffer, caster, entry);
                    feedback(commandBuffer, caster, "Cannot use " + program.moves[move].name + ": " + gate);
                    fail(context);
                }
            }
            return;
        }

        // A held channel this button opened CLOSES here — its OnEnd is the release, not a fresh cast.
        // Checked ahead of the Finished gate so an interaction that ends without finishing (a cancel,
        // a client drop) can never strand an endless channel, and it consumes the press so neither the
        // tap toggle nor the hold cast below sees a release that was only ever the door shutting.
        // FLAG_HELD-scoped, so a TIMED channel of the same ability started elsewhere is left alone.
        if (AbilityActivator.endHeldChannel(store, caster, abilityId))
        {
            AbilityActivator.cancelCharge(store, commandBuffer, caster, entry);
            return;
        }

        // Past here only a completed RELEASE / cancel acts. A press that never finished, or that
        // finished as a cancel, INTERRUPTS the hold: it commits nothing, which is exactly what a
        // dropped press should leave behind.
        if (context.getState().state != InteractionState.Finished || chargeValue < 0.0f)
        {
            AbilityActivator.cancelCharge(store, commandBuffer, caster, entry);
            return;
        }

        // A TAP meant something else — select the slot, fire a tap door. The hold it opened is
        // cancelled rather than released, so no cooldown was spent and no cost was taken: this is
        // the case the deferred cooldown exists for.
        if (chargeValue < tapSeconds)
        {
            AbilityActivator.cancelCharge(store, commandBuffer, caster, entry);
            handleTap(store, commandBuffer, caster, loadout, program, abilityId, entry, chargeValue);
            return;
        }

        // HOLD — select this slot if it wasn't, then let go of the charge, which walks the cast on
        // into its payload. A move with no charge segment never opened one and falls through to
        // the release cast below.
        if (loadout.highlight() != loadoutSlot) loadout.setHighlight(loadoutSlot);
        if (AbilityActivator.releaseCharge(store, commandBuffer, caster, entry)) return;
        chargeCastEntry(commandBuffer, caster, abilityId, program, chargeValue);
    }

    /**
     * Recognises TAP SEQUENCES on this button and fires {@link OnSlotTapTrigger} doors on the tapped
     * ability, then hands off to {@link #onTap} for the ordinary select/cast behaviour. An ability
     * that declares no tap door takes a path identical to calling {@link #onTap} directly, tracking
     * nothing. Only a tap can be part of a sequence — the HOLD path never routes through here.
     *
     * <p>The fire is scoped to the tapped ability's own book slot, so a double tap on one loadout
     * button can never open a tap door on a different ability that happens to declare one.
     */
    private void handleTap(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                           AbilityLoadout loadout, AbilityProgram program, String abilityId,
                           int entry, float chargeValue)
    {
        // No tap door on this ability — behave exactly as a plain slot button, tracking nothing.
        if ((program.triggerMask & OnSlotTapTrigger.FAMILY.bit()) == 0)
        {
            onTap(store, commandBuffer, caster, loadout, program, abilityId, entry, chargeValue);
            return;
        }

        boolean selects = loadout.highlight() != loadoutSlot;

        // Withhold the DESELECT half only when it would actually destroy something: a deselect while
        // another input is mid-charge tears that cast down (CastMove re-resolves the ability from the
        // loadout selection, finds nothing, and fails), which is exactly the double-tap-while-charging
        // case the arm has to survive. With nothing in flight there is nothing to protect, so a plain
        // tap keeps deselecting the way it always has — suppressing unconditionally made single taps
        // stop unselecting, which is a worse trade than the blink it avoided.
        boolean wouldDisturbCast = !selects && suppressDeselect && hasLiveHold(commandBuffer, caster);
        if (!wouldDisturbCast)
            onTap(store, commandBuffer, caster, loadout, program, abilityId, entry, chargeValue);

        World world = store.getExternalData().getWorld();
        long window = Math.max(1L, (long) (tapWindowSeconds * world.getTps()));
        SlotTapTracker tracker = ensureTracker(store, commandBuffer, caster);
        int taps = tracker.record(loadoutSlot, world.getTick(), window, selects);

        int bookSlot = AbilityBooks.slotOf(commandBuffer, caster, abilityId);
        if (bookSlot < 0) return; // not learned — nothing to fire against

        fireTap(store, commandBuffer, caster, bookSlot, OnSlotTapTrigger.Source.Focus, taps, loadoutSlot);
        if (selects)
            fireTap(store, commandBuffer, caster, bookSlot, OnSlotTapTrigger.Source.Select, tracker.selectCount(), loadoutSlot);

        // Start a fresh sequence once the longest authored sequence has been reached. Without this a
        // player who taps faster than they meant to walks the count straight past every door — runs of
        // taps=8,9,10 that could never match a Taps:2 door again until the window lapsed, so SPAMMING
        // the button was strictly worse than tapping twice.
        if (taps >= maxTapSequence) tracker.reset();
    }

    /**
     * Whether any cast input is mid-charge right now, so a deselect would tear it down. Read off
     * the live casts rather than a scratch array: the hold IS the cast now.
     */
    private static boolean hasLiveHold(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster)
    {
        return AbilityActivator.chargingCast(commandBuffer, caster, SlotRegistry.PRIMARY) != null
            || AbilityActivator.chargingCast(commandBuffer, caster, SlotRegistry.SECONDARY) != null;
    }

    /** Fires every {@code OnSlotTap} door on ONE book slot; {@code matches} filters source + count. */
    private static void fireTap(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                int bookSlot, OnSlotTapTrigger.Source source, int taps, int loadoutSlot)
    {
        TriggerDispatch.dispatch(store, commandBuffer, caster, OnSlotTapTrigger.FAMILY,
            new OnSlotTapTrigger.Tap(source, taps, loadoutSlot), null, null, bookSlot);
    }

    /**
     * The caster's tap scratch. A tap sequence spans SEPARATE interaction runs on different ticks, so
     * this component has to survive between them — it is read from the command buffer first and the
     * store second, because a component added through the buffer on the previous tap may only be
     * visible on the store by the time the next one arrives. Getting this wrong is silent: every tap
     * would allocate a fresh tracker and the count would never leave 1.
     */
    private static SlotTapTracker ensureTracker(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                                Ref<EntityStore> caster)
    {
        SlotTapTracker tracker = commandBuffer.getComponent(caster, SlotTapTracker.getComponentType());
        if (tracker != null) return tracker;
        tracker = store.getComponent(caster, SlotTapTracker.getComponentType());
        if (tracker != null) return tracker;
        tracker = new SlotTapTracker();
        commandBuffer.putComponent(caster, SlotTapTracker.getComponentType(), tracker);
        return tracker;
    }

    /**
     * Resolves a TAP — a press released inside {@link #tapSeconds} — into the two tap-cast shortcuts
     * or the select/deselect toggle. Reached through {@link #handleTap}, which may withhold the call
     * entirely to suppress an intermediate deselect mid-sequence.
     */
    protected void onTap(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                         AbilityLoadout loadout, AbilityProgram program, String abilityId,
                         int entry, float chargeValue)
    {
        tap(store, commandBuffer, caster, loadout, program, abilityId, loadoutSlot, entry, chargeValue);
    }

    /**
     * A slot tap, for callers that are not this button — the ability WHEEL, whose tiles mean "do what
     * my slot key does". Extracted rather than reimplemented because the three-way answer below is
     * not guessable from outside: whether a tap fires, charges or merely selects depends on how the
     * ability binds its moves, and a menu that got that wrong would silently disagree with the
     * keyboard for exactly the abilities players use the menu for.
     *
     * @param loadoutSlot slot index within the ACTIVE bar (what {@code loadout.highlight()} compares
     *                    against), not a book slot
     * @param chargeValue seconds the input was held; 0 for a menu click
     */
    public static void tap(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                           AbilityLoadout loadout, AbilityProgram program, String abilityId,
                           int loadoutSlot, float chargeValue)
    {
        tap(store, commandBuffer, caster, loadout, program, abilityId, loadoutSlot,
            entryOrdinal(program, stateBitOf(commandBuffer, caster, program)), chargeValue);
    }

    private static void tap(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                            AbilityLoadout loadout, AbilityProgram program, String abilityId,
                            int loadoutSlot, int entry, float chargeValue)
    {
        // A single-slot ability — a plain ability, or one whose moves all bind to ONE input slot
        // (variants of a single Primary move: sneak / in-air resolve on the same slot) — has nothing a
        // persistent selection would arm separately, so a tap FIRES its entry move directly (a quick
        // press) and leaves the bar unselected. Only an ability that binds moves to two-or-more DIFFERENT
        // slots (Pull_Orb's Focus/Primary/Secondary) needs a selection so each slot stays independently
        // castable; a chargeable/channeled entry keeps the toggle too, so a HOLD can charge/channel it.
        int stateBit = stateBitOf(commandBuffer, caster, program);
        if (!isMultiSlot(program, stateBit) && entryIsInstant(store, commandBuffer, caster, program, entry))
        {
            chargeCastEntry(commandBuffer, caster, abilityId, program, -1.0f); // -1 = no charge (instant)
            if (loadout.highlight() == loadoutSlot) loadout.clearHighlight();
            return;
        }

        // A CastAtFull entry is also tap-castable: its HOLD auto-fires at MaxSeconds (above), so a
        // persistent selection gains nothing — the tap casts with the short held time (chargeLevel 0)
        // and the move's own payload branches tap-vs-full on ChargeLevel.
        if (!isMultiSlot(program, stateBit) && entryDeclaresCastAtFull(store, commandBuffer, caster, program, entry))
        {
            chargeCastEntry(commandBuffer, caster, abilityId, program, chargeValue);
            if (loadout.highlight() == loadoutSlot) loadout.clearHighlight();
            return;
        }

        // Otherwise toggle selection (arm/disarm Primary/Secondary for this slot's ability).
        if (loadout.highlight() == loadoutSlot)
        {
            loadout.clearHighlight();
            feedback(commandBuffer, caster, "Deselected " + abilityId);
        }
        else
        {
            loadout.setHighlight(loadoutSlot);
            feedback(commandBuffer, caster, "Selected " + abilityId + " - Primary/Secondary cast its moves (hold to charge)");
        }
    }

    /** Casts the ability's entry move (its sole-slot move, else the Use-slot move) with the held charge, or
     *  the whole ability when it has no resolvable move. {@code chargeValue} = -1 fires it instantly. */
    private static void chargeCastEntry(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, 
                                        String abilityId, AbilityProgram program, float chargeValue)
    {
        Store<EntityStore> store = commandBuffer.getStore();
        int entry = entryOrdinal(program, stateBitOf(commandBuffer, caster, program));
        if (program.hasMoves())
        {
            int bookSlot = AbilityBooks.slotOf(commandBuffer, caster, abilityId);
            int move = AbilityActivator.resolveMoveAtOrdinal(store, commandBuffer, caster, program, bookSlot, entry);
            if (move >= 0)
            {
                CastResult gate = AbilityActivator.precheckMove(store, commandBuffer, caster, abilityId, move);
                if (gate == CastResult.OK)
                    AbilityActivator.castMove(store, commandBuffer, caster, abilityId, move, null, entry, chargeValue);
                else if (gate != CastResult.BUSY)
                    feedback(commandBuffer, caster, "Cannot use " + program.moves[move].name + ": " + gate);
                return;
            }
        }
        // No resolvable move / a plain ability — cast the whole ability on its entry slot.
        AbilityApi.requestCast(commandBuffer, caster, abilityId, AbilityCastRequestEvent.Origin.PLAYER,
            chargeValue, false, entry);
    }

    /**
     * Whether this ability binds default moves to two-or-more DIFFERENT input slots (Pull_Orb's
     * Focus/Primary/Secondary) — the ONLY case a tap must SELECT for, so each slot stays independently
     * castable. A plain ability, or one whose moves all share a SINGLE slot (variants of one Primary move:
     * sneak / in-air), is not multi-slot: a tap just fires it.
     */
    private static boolean isMultiSlot(AbilityProgram program, int stateBit)
    {
        if (!program.hasMoves()) return false;
        int sole = SlotRegistry.NONE;
        for (AbilityProgram.Move move : program.moves)
        {
            if (move.bindIndex < 0 || move.bindIndex >= program.bindOrdinals.length) continue; // override-only
            if (!AbilityProgram.inState(move, stateBit)) continue; // not dispatchable in this state
            int ordinal = program.bindOrdinals[move.bindIndex];
            if (sole == SlotRegistry.NONE) sole = ordinal;
            else if (sole != ordinal) return true;
        }
        return false;
    }

    /**
     * The state bit to test moves against for this program on its own book slot, or {@code -1}
     * ("every state") when the caster hasn't learned it — an unlearned program has no slot to
     * hold a state, and hiding its state moves would make the button read as single-slot and
     * silently change what a tap means.
     *
     * <p>Threaded through the shape questions below rather than recomputed inside each, because
     * tap-vs-select must be decided against ONE state: answering "is this multi-slot" for the
     * Mobility set and "what is its entry slot" for the Default set would give a button whose
     * behaviour matches neither.
     */
    private static int stateBitOf(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, AbilityProgram program)
    {
        if (!program.hasStateMoves) return -1;
        return AbilityBooks.knows(access, ref, program.id) ? AbilityBooks.stateBit(access, ref, program.id, program) : -1;
    }

    /**
     * The single input slot every default-bound move of this ability shares (variants of one Primary move
     * collapse to that slot), or {@link SlotRegistry#NONE} when it binds no default move (a plain ability)
     * OR binds moves to two-or-more different slots — a non-NONE result names the sole slot.
     */
    private static int soleBindOrdinal(AbilityProgram program, int stateBit)
    {
        if (!program.hasMoves()) return SlotRegistry.NONE;
        int sole = SlotRegistry.NONE;
        for (AbilityProgram.Move move : program.moves)
        {
            if (move.bindIndex < 0 || move.bindIndex >= program.bindOrdinals.length) continue; // override-only
            if (!AbilityProgram.inState(move, stateBit)) continue; // not dispatchable in this state
            int ordinal = program.bindOrdinals[move.bindIndex];
            if (sole == SlotRegistry.NONE) sole = ordinal;
            else if (sole != ordinal) return SlotRegistry.NONE; // 2+ distinct slots — not single-slot
        }
        return sole;
    }

    /**
     * The input slot this button drives for an ability: its sole bind slot when single-slot (so a
     * Primary-only kit charges/casts on this button), else the {@code Use} slot (plain and multi-slot
     * abilities keep Use as their entry; Primary/Secondary drive the rest once the slot is selected).
     */
    private static int entryOrdinal(AbilityProgram program, int stateBit)
    {
        int sole = soleBindOrdinal(program, stateBit);
        return sole != SlotRegistry.NONE ? sole : USE_ORDINAL;
    }

    /**
     * Whether a press of this button can only CAST the entry move — a single-slot ability whose tap
     * fires it directly ({@link #entryIsInstant}) or direct-casts a {@code CastAtFull} hold
     * ({@link #entryDeclaresCastAtFull}). These are exactly the abilities for which the button owns no
     * selection toggle, so a gate the entry move cannot pass makes the whole press a no-op and it may
     * be refused on the spot. Everything else (multi-slot kits, chargeable entries that fall through to
     * the toggle) still has a tap meaning worth keeping when the entry move happens to be ungated.
     */
    private static boolean pressCastsEntry(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                           Ref<EntityStore> caster, AbilityProgram program, int entry)
    {
        if (isMultiSlot(program, stateBitOf(commandBuffer, caster, program))) return false;
        return entryIsInstant(store, commandBuffer, caster, program, entry)
            || entryDeclaresCastAtFull(store, commandBuffer, caster, program, entry);
    }

    /**
     * Whether the entry move a tap would fire (the move resolved on {@code entry}, else the plain ability's
     * synthetic timeline move) is an instant activation — no charge window and no channel, so nothing is
     * gained by holding. Chargeable/channeled entries return false so the tap falls through to the selection
     * toggle and a HOLD can charge/channel them.
     */
    private static boolean entryIsInstant(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                          Ref<EntityStore> caster, AbilityProgram program, int entry)
    {
        int bookSlot = AbilityBooks.slotOf(commandBuffer, caster, program.id);
        int move = AbilityActivator.resolveMoveAtOrdinal(store, commandBuffer, caster, program, bookSlot, entry);
        AbilityProgram.Move entryMove;
        if (move >= 0) entryMove = program.moves[move];
        else if (program.timeline.length > 0) entryMove = program.timeline[0]; // plain ability: the synthetic program move
        else return true;
        return entryMove.chargeMaxSeconds == null && entryMove.channel == null;
    }

    /**
     * Whether the entry move a tap would fire declares a root Chargeable with {@code CastAtFull} — the
     * hold auto-fires it at MaxSeconds, so a tap can direct-cast (short charge, chargeLevel 0) instead of
     * falling into the selection toggle. Same resolution shape as {@link #entryIsInstant}.
     */
    private static boolean entryDeclaresCastAtFull(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                                   Ref<EntityStore> caster, AbilityProgram program, int entry)
    {
        int bookSlot = AbilityBooks.slotOf(commandBuffer, caster, program.id);
        int move = AbilityActivator.resolveMoveAtOrdinal(store, commandBuffer, caster, program, bookSlot, entry);
        AbilityProgram.Move entryMove;
        if (move >= 0) entryMove = program.moves[move];
        else if (program.timeline.length > 0) entryMove = program.timeline[0]; // plain ability: the synthetic program move
        else return false;
        return entryMove.chargeCastAtFull && entryMove.chargeMaxSeconds != null;
    }

    /**
     * Whether an already-resolved move declares a HELD channel — a {@code Channeled} whose Duration
     * scales to 0 at the caster's level, i.e. "until released".
     *
     * <p>The press/release door, not a charge window: such a move must open on the press through
     * {@link AbilityActivator.Door#HELD} and close on the release. Read at the LIVE level rather than
     * level 1 (the shortcut {@code CastAbilityInteraction.isHoldAbility} takes) so a channel authored
     * to start endless and gain a finite duration with mastery — or the reverse — is classified by
     * what it actually is for this caster right now.
     */
    private static boolean declaresHeldChannel(AbilityProgram program, ComponentAccessor<EntityStore> access,
                                               Ref<EntityStore> ref, String abilityId, int move)
    {
        if (move < 0 || move >= program.moves.length) return false;
        AbilityProgram.ChannelSpec channel = program.moves[move].channel;
        if (channel == null) return false;
        int level = AbilityBooks.knows(access, ref, abilityId)
            ? AbilityBooks.level(access, ref, abilityId, program) : 1;
        return channel.durationSeconds.get(level) <= 0.0f;
    }

    /** Server-side cancel: ends the chain through the engine's failed branch (CastAbilityInteraction#fail twin —
     *  that one is protected outside this hierarchy). */
    private void fail(InteractionContext context)
    {
        context.getState().state = InteractionState.Failed;
        if (context.hasLabels()) context.jump(context.getLabel(next != null ? next.size() : 0));
    }

    protected static void feedback(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, String text)
    {
        PlayerRef player = commandBuffer.getComponent(caster, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw(text));
    }
}
