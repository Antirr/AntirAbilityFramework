package me.antir.abilityframework.builtin.ability.interactions;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.MovementDirection;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.ChargingInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.ability.api.events.CastRequest;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutBar;
import me.antir.abilityframework.builtin.ability.data.program.MoveBinds;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.runtime.input.MovementArbiter;
import me.antir.abilityframework.builtin.ability.components.runtime.input.InputState;
import me.antir.abilityframework.builtin.ability.data.cast.Gestures;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.cast.Modifiers;
import me.antir.abilityframework.builtin.ability.data.cast.MoveStates;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import me.antir.abilityframework.builtin.ability.systems.CastTrace;
import me.antir.abilityframework.builtin.ability.systems.GestureSystems;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * The cast button: turns a press into a {@link CastRequest} dispatched inline, this tick, through the
 * interaction's command buffer ({@code CommandBuffer.invoke} runs the gates and defers their writes).
 *
 * <pre>
 * // slot 0 of whichever bar is focused, as the primary button:
 * { "Type": "CastAbility", "Slot": 0, "Input": "Primary" }
 * // one specific bar's slot, regardless of focus:
 * { "Type": "CastAbility", "Bar": "Technique", "Slot": 2, "Input": "Secondary" }
 * // no slot: the SELECTED ability's secondary move:
 * { "Type": "CastAbility", "Input": "Secondary" }
 * // ability-bound item: casts its own move for any wielder, learned or not:
 * { "Type": "CastAbility", "Ability": "Fire_Ball" }
 * // four-key kit: each key is a slot, a held modifier re-points all four at another bar
 * { "Type": "CastAbility", "Input": "Use", "Slot": 0, "Bars": [ "Techniques", "Techniques1" ],
 *   "Chord": { "Modifier": "Alt", "Slot": 0, "Bars": [ "Utility", "Utility1" ] } }
 * </pre>
 *
 * <ul>
 * <li>{@code Slot} picks the ability, {@code Input} picks its move. An ability with no moves ignores the
 *     input and casts its top-level {@code Execute}.</li>
 * <li>With {@code Slot} the press is a slot key (addresses that slot, focuses it unless {@code Select}
 *     is off); without it the press is a move button on whatever is selected.</li>
 * <li>{@link #input} is the move the press means, not the key it came from. Slot keys in the four-key kit
 *     all name {@code "Use"}: a key spelt with its own name hits no bind row and is quietly denied
 *     {@code unbound} while {@link #point} still moves the cursor.</li>
 * <li>The selection is re-read every tick of a hold (the interaction is shared config and cannot
 *     remember it). Moving the selection mid-hold orphans the cast, which {@code AbilityCast.heldTick}
 *     sweeps.</li>
 * </ul>
 */
public class CastAbilityInteraction extends ChargingInteraction
{
    public static final BuilderCodec<CastAbilityInteraction> CODEC;

    /** No {@code Slot} authored: the press addresses whatever the bar has selected. */
    private static final int SLOT_SELECTED = -1;

    @Nullable
    private String ability;
    @Nullable
    private String bar;
    /**
     * A set of bars this key follows: whichever the owner is currently on
     * ({@code AbilityLoadoutComponent.recentBarOf}), read without claiming focus, so a cycling Pick moves
     * the keys and layers stay independent. {@link #bar} is the fallback for an owner on none of them.
     */
    @Nullable
    private String[] bars;
    private int slot = SLOT_SELECTED;

    /**
     * Whether a slot key focuses the slot it presses so the slotless buttons follow. Off for bars whose
     * slots are fixed roles (a combat deck's block, dodge), where a role key must not drag the cursor.
     */
    private boolean select = true;

    /**
     * Whether a press that addressed nothing ends through {@code Failed}. A gate refusal never takes this
     * branch, so a cooldown cannot trigger a fallback such as cycling the bar.
     */
    private boolean failOnMiss;

    /**
     * Where a press that addressed nothing goes, resolved in this same operation.
     *
     * <p>A {@code Failed} branch cannot hold a {@code Cast}: Cast is a {@link ChargingInteraction} that
     * waits for client sync, the client never predicted the jump (it hinges on server-only state), and
     * the engine times the chain out ("Client failed to send client data"). {@code Failed} may hold only
     * instant interactions such as {@code CycleBar}; this key is the Cast equivalent.
     */
    @Nullable
    private Fallback fallback;

    /** Where an unaddressed press lands: a bar and slot, or a fixed ability. */
    private static final class Fallback
    {
        @Nullable
        private String bar;
        private int slot = SLOT_SELECTED;
        @Nullable
        private String ability;

        /**
         * Whether this fallback may displace a parked cast whose ability is {@code "Exclusive"}. Off by
         * default so a punch yields to a channel; the dodge sets it so a channel can be dodged out of.
         */
        private boolean displaces;

        private Fallback() {}

        private boolean isFixed() {
            return this.ability != null && !this.ability.isEmpty();
        }

        private static final BuilderCodec<Fallback> CODEC = BuilderCodec
            .builder(Fallback.class, Fallback::new)
            .append(new KeyedCodec<>("Bar", Codec.STRING), (f, v) -> f.bar = v, f -> f.bar)
            .documentation("Bar the fallback slot is read from; omit for whichever bar is focused.").add()
            .<Integer>append(new KeyedCodec<>("Slot", Codec.INTEGER),
                (f, v) -> f.slot = v != null && v >= 0 ? v : SLOT_SELECTED, f -> f.slot < 0 ? null : f.slot)
            .documentation("Loadout slot the fallback addresses; omit for whichever slot that bar has "
                + "SELECTED, which is what a press aimed at a control bar's current role wants.").add()
            .append(new KeyedCodec<>("Ability", Codec.STRING), (f, v) -> f.ability = v, f -> f.ability)
            .documentation("A fixed ability to cast instead, bypassing the loadout and the learned gate.").add()
            .append(new KeyedCodec<>("Displaces", Codec.BOOLEAN),
                (f, v) -> f.displaces = v != null && v, f -> f.displaces)
            .documentation("Whether this fallback may end a parked cast whose ability declared "
                + "\"Exclusive\": true. Off by default, so a fall-through never costs somebody the "
                + "channel they are standing in. Set by a dodge, which is how a player gets OUT of "
                + "one and must not be taken away by it.").add()
            .build();
    }

    /**
     * Where this key points while a modifier is held: the same slot keys address another bar.
     * ({@code Modifier} on a move picks another move of the same ability; this picks the bar, earlier.)
     *
     * <ul>
     * <li>While held, the chorded target wins even when its slot is empty; nothing implicit falls back to
     *     the unchorded bar ({@link #fallback} still applies).</li>
     * <li>No {@code Chord} authored: the modifier is ignored.</li>
     * </ul>
     */
    @Nullable
    private Chord chord;

    /** Where a press made under a held modifier points instead: a bar (or a set), and a slot. */
    private static final class Chord
    {
        /** The modifier that arms it, interned. {@link Modifiers#NONE} makes the whole block inert. */
        private int modifier = Modifiers.NONE;
        @Nullable
        private String bar;
        @Nullable
        private String[] bars;
        private int slot = SLOT_SELECTED;
        /** Whether the chorded press moves its bar's cursor; null inherits the root's {@code Select}. */
        @Nullable
        private Boolean select;

        private Chord() {}

        private static final BuilderCodec<Chord> CODEC = BuilderCodec
            .builder(Chord.class, Chord::new)
            .append(new KeyedCodec<>("Modifier", Codec.STRING),
                (c, v) -> c.modifier = Modifiers.intern(v),
                c -> c.modifier == Modifiers.NONE ? null : Modifiers.name(c.modifier))
            .documentation("The modifier key that arms this layer — the Name a Modifier root holds. "
                + "Omit and the block is inert.").add()
            .append(new KeyedCodec<>("Bar", Codec.STRING), (c, v) -> c.bar = v, c -> c.bar)
            .documentation("Bar the chorded press reads its slot from; omit for whichever bar is focused.").add()
            .append(new KeyedCodec<>("Bars", new ArrayCodec<>(Codec.STRING, String[]::new)),
                (c, v) -> c.bars = v != null && v.length > 0 ? v : null, c -> c.bars)
            .documentation("A SET of bars to follow instead of one name — whichever of them the owner is "
                + "currently on, so a key cycling the layer's bars moves what this press addresses. "
                + "Bar is the fallback for an owner who has never been on any of them.").add()
            .<Integer>append(new KeyedCodec<>("Slot", Codec.INTEGER),
                (c, v) -> c.slot = v != null && v >= 0 ? v : SLOT_SELECTED, c -> c.slot < 0 ? null : c.slot)
            .documentation("Loadout slot the chorded press addresses; omit for whichever slot that bar "
                + "has selected.").add()
            .append(new KeyedCodec<>("Select", Codec.BOOLEAN), (c, v) -> c.select = v, c -> c.select)
            .documentation("Whether the chorded press also focuses the slot it pressed. Omit to inherit "
                + "the root's own Select.").add()
            .build();
    }

    /**
     * Which bar and slot one press is about, after the chord. Resolved once per tick and passed down so
     * press, hold and release all agree on the target.
     */
    private static final class Target
    {
        /** The bar this press addresses, already resolved from a name or a set; null for the focused one. */
        @Nullable
        private final String bar;
        /** The slot the ASSET named, or -1 for a key that addresses whatever is selected. */
        private final int authored;
        private final boolean select;
        /** Whether the modifier was spent re-pointing the bar, so it must not also rewrite the move. */
        private final boolean consumed;

        private Target(@Nullable String bar, int authored, boolean select, boolean consumed)
        {
            this.bar = bar;
            this.authored = authored;
            this.select = select;
            this.consumed = consumed;
        }
    }

    /**
     * Whether this press was made under the layer key, latched at the press: the layer key is usually
     * released first, and re-reading it mid-hold would move the target and strand the cast. In the
     * instance store because the interaction object is shared asset config.
     */
    private static final MetaKey<Boolean> CHORDED = Interaction.META_REGISTRY.registerMetaObject(i -> null);

    /** Which button this is, interned. {@link Inputs#NONE} for a kit that binds only one. */
    private int input = Inputs.NONE;

    /**
     * The direction this press carries, authored rather than derived.
     *
     * <p>The client only fills {@code movementDirection} for {@code MovementConditionInteraction}, so a
     * Cast otherwise falls back to {@link MoveStates#derive}, which reads velocity and lags (a forward
     * dash inside a backward dash's decay reads {@code Back}). Put a {@code MovementCondition} in front
     * and give each branch a Cast naming its direction.
     */
    @Nullable
    private MovementDirection direction;

    /**
     * Seconds a slot key must be down before a move that wants the hold may start; 0 disables. Only slot
     * keys read it.
     *
     * <ul>
     * <li>A short press is raised as a {@link CastRequest#isTap() tap}; the resolve stage refuses it only
     *     when the move reached wants the hold ({@code Program#wantsHold}), so tap moves stay instant and
     *     a chant is not billed for a tier-0 exit.</li>
     * <li>Must stay under the gesture repeat window so a double tap reads as two taps. About a third of a
     *     second: deliberate taps often exceed 0.2s.</li>
     * </ul>
     */
    private float holdToCast;

    /** A press the resolve stage held back, until the hold lands. In the instance store (shared config). */
    private static final MetaKey<Press> HELD_BACK = Interaction.META_REGISTRY.registerMetaObject(i -> null);

    private static final class Press
    {
        private final int slot;
        private final int input;
        /** {@link #input} with no modifier held, or {@link Inputs#NONE}; the chord is decided at press time. */
        private final int fallback;
        /** The tick the button went down, so the eventual cast knows how late it is. */
        private final long tick;
        /** Whether the cursor was already on this slot: makes a tap a deselect rather than a select. */
        private final boolean wasSelected;
        /** The press reached no move; it never commits and is kept only for the unselect on release. */
        private final boolean unbound;
        /** Set once the hold landed and the cast was raised, after which this is an ordinary hold. */
        private boolean casting;

        private Press(int slot, int input, int fallback, long tick, boolean wasSelected, boolean unbound)
        {
            this.slot = slot;
            this.input = input;
            this.fallback = fallback;
            this.tick = tick;
            this.wasSelected = wasSelected;
            this.unbound = unbound;
        }
    }

    public CastAbilityInteraction()
    {
        // The engine defaults the charge bar on; an ability kit opts in per asset instead.
        this.displayProgress = false;
        // CancelOnOtherClick defaults on; pressing another ability button mid-hold is normal, and the
        // release would arrive as a cancel nothing acts on, stranding the hold.
        this.cancelOnOtherClick = false;
    }

    @Override
    protected void tick0(boolean firstRun, float time, @Nonnull InteractionType type, @Nonnull InteractionContext context, @Nonnull CooldownHandler cooldownHandler)
    {
        super.tick0(firstRun, time, type, context, cooldownHandler);

        // Diagnostic: ChargingInteraction waits for client sync, so a chain can start server-side and
        // never tick. This line tells that apart from a tick that swallowed the press.
        CastTrace.log("tick %s firstRun=%s time=%.2f slot=%d", type, firstRun, time, this.slot);

        Ref<EntityStore> entity = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || !entity.isValid() || commandBuffer == null)
        {
            CastTrace.log("  no entity or command buffer on the context — nothing can run");
            return;
        }

        // A key already down when its binding changed (item swap, override) starts this chain by
        // itself; RequireNewClick only guards a repeat of the same root. InputState keeps the input
        // disarmed until that echo is over.
        if (InputState.blocked(context, commandBuffer, entity, type))
        {
            // Root-id mismatch: the binding moved under the press. Unarmed latch: not settled yet.
            if (CastTrace.enabled())
            {
                InputState arm = commandBuffer.getComponent(entity, InputState.getComponentType());
                CastTrace.log("%s BLOCKED by InputState — chain root '%s', last observed '%s', armed %s",
                    type, context.getRootInteractionId(type),
                    arm != null ? arm.boundId(type) : "<no latch>",
                    arm != null ? String.valueOf(arm.armed(type)) : "<no latch>");
            }
            AbilityInteractions.fail(context);
            return;
        }

        boolean cancelled = AbilityInteractions.cancelled(context);
        boolean over = cancelled || context.getState().state == InteractionState.Finished;

        // Which LAYER this press belongs to. Decided on the first tick and remembered for the rest of
        // the press, so letting go of the layer key does not move the target out from under a hold.
        boolean chorded = firstRun
            ? latchChord(entity, commandBuffer, context)
            : Boolean.TRUE.equals(context.getInstanceStore().getMetaObject(CHORDED));

        Target target = target(entity, commandBuffer, chorded);
        int slot = effectiveSlot(entity, commandBuffer, target);

        if (firstRun)
        {
            // Clear what a previous press left, so no Press below means this press cast on contact.
            context.getInstanceStore().removeMetaObject(HELD_BACK);

            // Cancelled on the first tick is the client refusing the press.
            if (cancelled) return;
            activate(entity, commandBuffer, context, target, slot, !over);
            return;
        }

        // Held back for wanting a hold: nothing cast yet, only whether the key stays down long enough.
        Press held = context.getInstanceStore().getMetaObject(HELD_BACK);
        if (held != null && !held.casting)
        {
            // An unbound press never commits; it waits only so its release can still unselect.
            if (over) finishShortPress(entity, commandBuffer, context, target, held, cancelled);
            else if (!held.unbound && time >= this.holdToCast) commit(entity, commandBuffer, context, target, held, true);
            return;
        }

        // Matched by button and bar as well as slot: every key addresses the same selected slot, and a
        // fallback punch parks on another bar under the same slot number (AbilityCast#button, #bar).
        if (over) AbilitySystems.release(commandBuffer, entity, slot, this.input, target.bar, cancelled);
        else AbilitySystems.hold(commandBuffer, entity, slot, this.input, target.bar, AbilityInteractions.tick(commandBuffer));
    }

    /** Latches whether this press is chorded ({@link AbilityInteractions#layerHeld}). */
    private boolean latchChord(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                               InteractionContext context)
    {
        Chord layer = this.chord;
        boolean chorded = layer != null && AbilityInteractions.layerHeld(commandBuffer, entity, layer.modifier);

        if (chorded) context.getInstanceStore().putMetaObject(CHORDED, Boolean.TRUE);
        else context.getInstanceStore().removeMetaObject(CHORDED);
        return chorded;
    }

    /** The root's bar and slot, or the chord's when {@code chorded} (the latched answer, never re-read). */
    private Target target(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer, boolean chorded)
    {
        Chord layer = chorded ? this.chord : null;
        if (layer == null)
        {
            return new Target(barOf(entity, commandBuffer, this.bar, this.bars), this.slot, this.select, false);
        }

        return new Target(barOf(entity, commandBuffer, layer.bar, layer.bars), layer.slot,
            layer.select != null ? layer.select : this.select, true);
    }

    /**
     * One bar name out of a name, a set, or neither. A set answers with the member the owner was on most
     * recently and does not focus it, so a key press never drags focus between layers.
     */
    @Nullable
    private static String barOf(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                                @Nullable String name, @Nullable String[] set)
    {
        if (set == null || set.length == 0) return name;

        String found = AbilityApi.recentBar(commandBuffer, entity, set, name);
        return found != null ? found : name;
    }

    /**
     * The hold arrived: raise the press the tap was refused, and take the cursor. Raised with the wait
     * credited ({@code AbilityCast#holdCredit}), so a 1.5s charge step costs 1.5s of holding in total.
     *
     * @param down whether the button is still down; false for a hold the client saw end first
     */
    private void commit(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                        InteractionContext context, Target target, Press held, boolean down)
    {
        held.casting = true;
        CastRequest request = dispatch(entity, commandBuffer, context, target, held.slot, held.input, held.fallback,
            down, false, waited(commandBuffer, held));
        point(entity, commandBuffer, target, request, held.input);
    }

    /** How many ticks the button has been down, for the cast that is about to inherit the hold. */
    private static int waited(CommandBuffer<EntityStore> commandBuffer, Press held)
    {
        long elapsed = AbilityInteractions.tick(commandBuffer) - held.tick;
        return elapsed > 0L ? (int) Math.min(elapsed, Integer.MAX_VALUE) : 0;
    }

    /**
     * The button came up before the hold landed, so the move it reached never ran. The tap then only
     * moves the cursor: a tap on the slot the cursor was already on unselects it (the only unselect a
     * transient bar has for an ability with a real move set).
     *
     * <p>Guarded on the cursor still being on that slot (another key may have moved it) and on
     * {@code cancelled} (a press the client abandoned is not a finished one).
     */
    private void finishShortPress(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                                  InteractionContext context, Target target, Press held, boolean cancelled)
    {
        // The client's charge value is the better measure: the threshold may be crossed between two
        // server ticks, so a long-enough hold still casts, raised as already released. Never for an
        // unbound press, which has no move to become.
        if (!held.unbound && !cancelled && context.getClientState().chargeValue >= this.holdToCast)
        {
            commit(entity, commandBuffer, context, target, held, false);
            return;
        }

        if (cancelled || !held.wasSelected || !target.select) return;
        if (AbilityApi.selectedSlot(commandBuffer, entity, target.bar) != held.slot) return;
        // Not while that slot is still casting: a tap during its own hold is the first half of a gesture
        // (double tap to arm Maximum), and clearing the cursor would orphan the hold.
        if (AbilitySystems.holding(commandBuffer, entity, held.slot, target.bar)) return;

        // Same rule when nothing is held: a tap after a chant may be the first half of a double tap, so
        // the unselect waits out the repeat window. Unselecting now would make ChargeFocus drop the
        // standing charge and the arm's "When": "$Charge > 0" would fail.
        AbilityLoadoutComponent loadout = commandBuffer.getComponent(entity, AbilityLoadoutComponent.getComponentType());
        long due = deferUntil(entity, commandBuffer, loadout, target, held.slot);
        if (due > 0L)
        {
            CastTrace.log("short press on slot %d DEFERS its unselect to tick %d — the key carries a"
                + " gesture this ability binds", held.slot, due);
            loadout.deferDeselect(target.bar, held.slot, due);
            return;
        }
        AbilityApi.deselect(commandBuffer, entity, target.bar);
    }

    /**
     * The tick an unselect from this press must wait for, or 0 to unselect now. Only a press whose button
     * counts taps, on a slot whose selected ability binds one of that track's tap rows, waits; the wait is
     * the track's repeat window from the press, the span {@code MovementArbiter#tap} still joins.
     */
    private long deferUntil(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                            @Nullable AbilityLoadoutComponent loadout, Target target, int slot)
    {
        if (loadout == null || !Gestures.tapsButton(this.input)) return 0L;

        int track = Gestures.trackOf(Gestures.buttonKey(this.input));
        if (track == Gestures.NO_TRACK || Gestures.trackMaxTaps(track) <= 1) return 0L;

        LoadoutBar bar = barOrActive(loadout, target);
        AbilityKey key = bar != null ? bar.slot(slot) : AbilityKey.NONE;
        if (key.isNone()) return 0L;

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(commandBuffer, commandBuffer.getStore(), entity, key);
        if (compiled == null) return 0L;

        MoveBinds binds = compiled.binds();
        if (binds.isEmpty()) return 0L;

        // The structural question GestureSystems.fire asks. Conditions are not re-tested: a row that
        // would decline must still get its chance, since declining is how the press falls back to unselect.
        int end = Gestures.rowEnd(track);
        for (int row = Gestures.rowStart(track); row < end; row++)
        {
            if (Gestures.rowEdge(row) != Gestures.TAP || !binds.binds(Gestures.rowInput(row))) continue;

            int tps = AbilityInteractions.tps(commandBuffer);
            long pressed = pressedAt(commandBuffer, entity, track, slot);
            long from = pressed != Long.MIN_VALUE ? pressed : AbilityInteractions.tick(commandBuffer);
            return from + GestureSystems.ticks(Gestures.trackRepeatSeconds(track), tps);
        }
        return 0L;
    }

    /** When the sequence this press belongs to last counted a tap, or {@link Long#MIN_VALUE}. */
    private static long pressedAt(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity,
                                  int track, int slot)
    {
        ComponentType<EntityStore, MovementArbiter> type = MovementArbiter.getComponentType();
        MovementArbiter watch = type != null ? commandBuffer.getComponent(entity, type) : null;
        if (watch == null || !watch.fit() || watch.seqSlot(track) != slot) return Long.MIN_VALUE;
        return watch.lastTapAt(track);
    }

    /**
     * The loadout slot this press addresses, or -1 for none (a slotless button with nothing selected, no
     * loadout, or a fixed-{@code Ability} press, which consults no slot).
     */
    private int effectiveSlot(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer, Target target)
    {
        if (target.authored >= 0) return target.authored;
        if (fixed()) return -1;
        return AbilityApi.selectedSlot(commandBuffer, entity, target.bar);
    }

    /** Whether this key casts one authored {@code Ability} rather than reading a slot. */
    private boolean fixed() {
        return this.ability != null && !this.ability.isEmpty();
    }

    /** The bar a target names, or the focused one when it names none. */
    @Nullable
    private static LoadoutBar barOrActive(AbilityLoadoutComponent loadout, Target target)
    {
        return target.bar == null || target.bar.isEmpty() ? loadout.activeBar() : loadout.bar(target.bar);
    }

    /**
     * Raises the press.
     *
     * @param slot the resolved loadout slot, or -1 for none
     * @param held whether the button is still down; false for a press that finished inside the tick
     */
    private void activate(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                          InteractionContext context, Target target, int slot, boolean held)
    {
        // A slotless button with nothing selected has no ability to refuse; take the fallback directly.
        if (slot < 0 && !fixed())
        {
            CastTrace.log("press addressed NO SLOT (bar '%s' has nothing selected and the root authors"
                + " no Slot); fallback %s, failOnMiss %s", target.bar == null ? "<focused>" : target.bar,
                this.fallback != null, this.failOnMiss);
            if (!castFallback(entity, commandBuffer, context, held) && this.failOnMiss) fail(context);
            return;
        }

        // Which button this press means: normally the one authored; a completed tap sequence swaps in
        // the gesture's derived input. Counted for every press, including held-back ones, so a Taps:2
        // move stays reachable on a key whose Taps:1 move waits for a hold.
        int input = resolveTaps(entity, commandBuffer, slot, held);

        // A held modifier applied last, over the gesture's answer. NONE means no chord is declared and
        // the plain button stands. Skipped when the layer already spent the modifier (Target#consumed).
        int plain = input;
        int chord = target.consumed ? Inputs.NONE
            : Modifiers.apply(input, InputState.modifier(commandBuffer, entity, AbilityInteractions.tick(commandBuffer)));
        if (chord != Inputs.NONE) input = chord;

        // Fallback when the ability cannot answer what the press meant: undo whichever rewrite happened
        // last (chord, then gesture). The gesture half keeps a double tap from eating an unselect: a
        // Maximum double tap with nothing banked declines and falls back to the plain key (MoveResolve).
        int fallback = input != plain ? plain : (input != this.input ? this.input : Inputs.NONE);

        // Still only a tap? Never for a slotless button, which has no cursor to move instead.
        // The resolve stage decides whether the tap is enough (Program#wantsHold).
        boolean tap = this.holdToCast > 0.0f && target.authored >= 0;

        // Read before anything moves the cursor: it decides pick up vs put down.
        boolean wasSelected = tap && AbilityApi.selectedSlot(commandBuffer, entity, target.bar) == slot;

        CastRequest request = dispatch(entity, commandBuffer, context, target, slot, input,
            fallback, held, tap, 0);

        // A null ability is an empty slot or missing bar; unbound means no move on that button.
        CastTrace.log("slot %d of bar '%s' input '%s' tap %s held %s -> ability '%s'%s%s%s",
            slot, target.bar == null ? "<focused>" : target.bar, Inputs.name(input), tap, held,
            request.abilityId(),
            request.holdWanted() ? " HELD-BACK(wants hold)" : "",
            request.isUnbound() ? " UNBOUND(" + request.deniedBy() + ")" : "",
            request.isCancelled() ? " CANCELLED" : "");

        // Held back for wanting a hold: it only points the cursor meanwhile.
        if (request.holdWanted())
        {
            aim(entity, commandBuffer, target, request.ability(), input);

            Press pressed = new Press(slot, input, fallback, AbilityInteractions.tick(commandBuffer), wasSelected, false);
            context.getInstanceStore().putMetaObject(HELD_BACK, pressed);
            // Pressed and released inside one tick: settle the shortest tap here.
            if (!held) finishShortPress(entity, commandBuffer, context, target, pressed, false);
            return;
        }

        point(entity, commandBuffer, target, request, input);

        // Nothing was bound to this button. Distinct from a refusal (CastRequest#isUnbound).
        if (!request.isUnbound()) return;

        // The fallback first, then an authored Failed branch.
        if (castFallback(entity, commandBuffer, context, held)) return;
        if (this.failOnMiss)
        {
            fail(context);
            return;
        }

        // Unselect for a press that reached no move (e.g. a moves-only technique with nothing on Use):
        // without this it could be selected but never put down. Deferred to release through the same
        // Press, because the tap may still be the first half of a gesture that finishShortPress waits out.
        if (tap && wasSelected)
        {
            Press pressed = new Press(slot, input, fallback, AbilityInteractions.tick(commandBuffer), true, true);
            context.getInstanceStore().putMetaObject(HELD_BACK, pressed);
            if (!held) finishShortPress(entity, commandBuffer, context, target, pressed, false);
        }
    }

    /**
     * Sends a press that addressed nothing to the {@link #fallback}, in this same operation.
     *
     * <ul>
     * <li>One retry only: the fallback names its own bar or ability, so it cannot miss for the same reason.</li>
     * <li>Carries the press unchanged (button, direction, held), so an input policy keyed on the physical
     *     button settles a fallback dodge like a bound one.</li>
     * <li>{@code requireBoundMove} is not set: an ability with no move on this button runs its
     *     {@code Execute} rather than bouncing into nothing.</li>
     * </ul>
     *
     * @return whether a fallback was authored and dispatched
     */
    private boolean castFallback(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                                 InteractionContext context, boolean held)
    {
        Fallback to = this.fallback;
        if (to == null) return false;

        // Refused before dispatch when a parked cast is Exclusive (Program#exclusive()): the combat deck
        // pays for a swing on the press tick, so a later stop would be too late. Returns true so the
        // caller does not take its Failed branch either.
        if (exclusiveElsewhere(entity, commandBuffer, to))
        {
            CastTrace.log("fallback press on '%s' REFUSED — a parked cast is Exclusive and this press"
                + " only reached the fallback", Inputs.name(this.input));
            return true;
        }

        // A fallback naming a bar and no slot means that bar's selection. Resolved here because
        // LoadoutResolve returns on a negative slot and the press would silently land nowhere.
        int slot = to.isFixed() ? -1 : to.slot;
        if (slot < 0 && !to.isFixed()) slot = AbilityApi.selectedSlot(commandBuffer, entity, to.bar);

        CastRequest request = new CastRequest(commandBuffer.getStore(), commandBuffer, entity,
            "Input", CastRequest.Purpose.ACTIVATE);
        request.setSlot(slot)
            .setInput(this.input)
            .setButton(this.input)
            .setInputHeld(held)
            .setDirection(direction(context, commandBuffer, entity));

        if (to.isFixed()) request.setAbilityId(to.ability).setFixed(true);
        else request.setBar(to.bar);

        AbilitySystems.activate(request);

        CastTrace.log("fallback press on '%s' -> %s -> ability '%s'%s", Inputs.name(this.input),
            to.isFixed() ? "ability '" + to.ability + "'"
                : "slot " + slot + (to.slot < 0 ? " (selected)" : "")
                    + " of bar '" + (to.bar == null ? "<focused>" : to.bar) + "'",
            request.abilityId(), request.isCancelled() ? " CANCELLED(" + request.deniedBy() + ")" : "");
        return true;
    }

    /**
     * Whether a cast parked on some other bar is Exclusive and refuses to be displaced. A cast already on
     * the fallback's own bar does not count, so a combo string (each swing displacing the last) still
     * walks. A fixed-{@code Ability} fallback compares against null.
     */
    private static boolean exclusiveElsewhere(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                                              Fallback to)
    {
        if (to.displaces) return false;

        AbilityCast standing = commandBuffer.getComponent(entity, AbilityCast.getComponentType());
        if (standing == null || standing.program == null || !standing.program.exclusive()) return false;

        return !java.util.Objects.equals(standing.bar, to.isFixed() ? null : to.bar);
    }

    /**
     * Raises the press; the one place a {@link CastRequest} is built so every route carries the same fields.
     *
     * @param fallback what {@code input} meant unmodified, or {@link Inputs#NONE}
     *                 ({@link CastRequest#fallbackInput()})
     * @param waited   ticks the press had already been down before it was raised
     */
    private CastRequest dispatch(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                                 InteractionContext context, Target target, int slot, int input, int fallback,
                                 boolean held, boolean tap, int waited)
    {
        CastRequest request = new CastRequest(commandBuffer.getStore(), commandBuffer, entity,
            "Input", CastRequest.Purpose.ACTIVATE);
        // A key with somewhere else to go (Failed or Fallback) must not be answered by a moveless
        // ability's top-level Execute, or the fallback would be unreachable.
        request.setRequireBoundMove(this.failOnMiss || this.fallback != null);
        request.setSlot(slot).setInput(input).setFallbackInput(fallback).setButton(this.input)
            .setInputHeld(held).setTap(tap).setHoldCredit(waited)
            .setDirection(direction(context, commandBuffer, entity));

        if (fixed()) request.setAbilityId(this.ability).setFixed(true);
        else request.setBar(target.bar);

        AbilitySystems.activate(request);
        return request;
    }

    /**
     * Points the cursor at the slot a press cast from, and leases it back if the ability has nothing for
     * another button. Only when the slot held something, so the cursor never walks onto an empty slot; a
     * gate refusal still counts, so the cursor agrees with what was pressed.
     */
    private void point(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                       Target target, CastRequest request, int input)
    {
        if (!target.select || target.authored < 0 || request.ability() == null) return;

        AbilityApi.select(commandBuffer, entity, target.bar, target.authored);
        leaseIfTransient(entity, commandBuffer, target, request.ability(), input);
    }

    /**
     * Points the cursor for a press that cast nothing (the tap half of a slot key). Only for an ability
     * with a move on some other button, else the cursor would strand the mouse (Reverse Technique
     * leaves the HUD alone; Pull Orb takes the cursor). A move that only opens a wheel does not count
     * ({@code ProgramRegistry.Compiled#bindsAnyOtherMove}). A bar that holds its selection always takes it.
     */
    private void aim(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                     Target target, @Nullable AbilityKey ability, int input)
    {
        if (!target.select || target.authored < 0 || ability == null) return;

        AbilityLoadoutComponent loadout = commandBuffer.getComponent(entity, AbilityLoadoutComponent.getComponentType());
        if (loadout == null) return;

        LoadoutBar bar = barOrActive(loadout, target);
        if (bar == null) return;

        if (!bar.holdsSelection())
        {
            ProgramRegistry.Compiled compiled = AbilityPrograms.of(commandBuffer, entity, ability);
            if (compiled != null && !compiled.bindsAnyOtherMove(input)) return;
        }
        loadout.select(bar.name(), target.authored);
    }

    /**
     * Takes a selection lease when the bar does not hold its cursor and the ability has nothing for
     * another button to press, so clap/feint/toggle/moveless techniques flash and hand the cursor back.
     *
     * <ul>
     * <li>Decided by the entity's compiled binds, not the file: a mod-added Secondary keeps the cursor.</li>
     * <li>A chooser is not a move set: an ability whose only other bind opens a wheel (Veil, domains) takes
     *     the lease ({@code Compiled#bindsAnyOtherMove}).</li>
     * </ul>
     *
     * @param input the button this press meant (a completed gesture's derived input, not necessarily the
     *              authored one)
     */
    private void leaseIfTransient(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                                  Target target, AbilityKey ability, int input)
    {
        AbilityLoadoutComponent loadout = commandBuffer.getComponent(entity, AbilityLoadoutComponent.getComponentType());
        if (loadout == null) return;

        LoadoutBar bar = barOrActive(loadout, target);
        if (bar == null || bar.holdsSelection()) return;

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(commandBuffer, entity, ability);
        if (compiled != null && compiled.bindsAnyOtherMove(input)) return;

        loadout.leaseSelection(bar.name(), target.authored, AbilityInteractions.tick(commandBuffer));
    }

    /**
     * Which way this press was going: the authored {@link #direction}, then the client's sync field
     * (normally {@code None} for a Cast, but free to read), then motion.
     */
    private MovementDirection direction(InteractionContext context, CommandBuffer<EntityStore> commandBuffer,
                                        Ref<EntityStore> entity)
    {
        return this.direction != null ? this.direction : AbilityInteractions.direction(context, commandBuffer, entity);
    }

    /**
     * Ends the chain through the engine's {@code Failed} branch. The jump is required: setting the state
     * alone never runs the authored branch, since {@code ChargingInteraction} only jumps for a failure
     * the client reported.
     */
    private void fail(InteractionContext context)
    {
        AbilityInteractions.fail(context);
        if (context.hasLabels()) context.jump(context.getLabel(this.next != null ? this.next.size() : 0));
    }

    /**
     * Counts this press into the button's tap sequence and returns the input the press now means.
     *
     * <p>Never waits: the first press dispatches instantly as itself, and a completing press supersedes
     * what the earlier one started on the same slot. A button nothing taps costs one static check
     * ({@link Gestures#tapsButton}).
     *
     * @return the authored input, or a gesture's derived input when a sequence just completed
     */
    private int resolveTaps(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer, int slot, boolean held)
    {
        if (!Gestures.tapsButton(this.input)) return this.input;

        int track = Gestures.trackOf(Gestures.buttonKey(this.input));
        if (track == Gestures.NO_TRACK) return this.input;

        long tick = AbilityInteractions.tick(commandBuffer);
        int tps = AbilityInteractions.tps(commandBuffer);

        // Through PendingAttach: a command buffer cannot see its own pending adds, and two
        // presses in one tick would queue two attaches and break the flush.
        ComponentType<EntityStore, MovementArbiter> type = MovementArbiter.getComponentType();
        MovementArbiter watch = type != null
            ? PendingAttach.attach(commandBuffer, entity, type, MovementArbiter::new, tick) : null;
        if (watch == null || !watch.fit()) return this.input;

        // No release yet, so the press counts as an instantaneous tap; a hold after the sequence is the
        // charge that gesture starts.
        int count = watch.tap(track, tick,
            GestureSystems.ticks(Gestures.trackRepeatSeconds(track), tps), slot, 0L);

        // Past anything this button can complete: start over rather than lock the button for the window.
        if (count > Gestures.trackMaxTaps(track))
        {
            watch.clearSequence(track);
            count = watch.tap(track, tick, 0L, slot, 0L);
        }

        int end = Gestures.rowEnd(track);
        for (int row = Gestures.rowStart(track); row < end; row++)
        {
            if (Gestures.rowEdge(row) != Gestures.TAP || Gestures.rowTaps(row) != count) continue;

            // Supersede what the earlier press of this sequence started, on this slot with this button
            // only (the slot is shared with every key in the kit).
            GestureSystems.supersede(commandBuffer, entity, slot, this.input);
            watch.clearSequence(track);
            // The sequence completed, so its opening tap was not an unselect; cancel the deferred one or
            // it would land a tick later and put down what the gesture just selected.
            AbilityLoadoutComponent loadout = commandBuffer.getComponent(entity, AbilityLoadoutComponent.getComponentType());
            if (loadout != null) loadout.cancelDeferredDeselect();
            return Gestures.rowInput(row);
        }
        return this.input;
    }

    /** Reads a {@code MovementDirection} name case-insensitively; unrecognised reads as unauthored. */
    @Nullable
    private static MovementDirection parseDirection(@Nullable String authored)
    {
        if (authored == null || authored.isEmpty()) return null;
        for (MovementDirection candidate : MovementDirection.VALUES)
        {
            if (candidate.name().equalsIgnoreCase(authored)) return candidate;
        }
        return null;
    }

    static
    {
        CODEC = BuilderCodec.builder(CastAbilityInteraction.class, CastAbilityInteraction::new, ChargingInteraction.CODEC)
                .append(new KeyedCodec<>("Ability", Codec.STRING), (i, v) -> i.ability = v, i -> i.ability)
                .documentation("A fixed ability, bypassing the loadout and the learned gate. Omit to cast from a slot.").add()
                .append(new KeyedCodec<>("Bar", Codec.STRING), (i, v) -> i.bar = v, i -> i.bar)
                .documentation("Bar to read the slot from; omit for whichever bar is focused.").add()
                .append(new KeyedCodec<>("Bars", new ArrayCodec<>(Codec.STRING, String[]::new)),
                    (i, v) -> i.bars = v != null && v.length > 0 ? v : null, i -> i.bars)
                .documentation("A SET of bars to follow instead of one name — whichever of them the owner is "
                    + "currently on, so a Pick that cycles the set moves what these keys address while "
                    + "focus is free to sit elsewhere. Bar is the fallback for an owner who has never "
                    + "been on any of them.").add()
                .<Integer>append(new KeyedCodec<>("Slot", Codec.INTEGER),
                    (i, v) -> i.slot = v != null && v >= 0 ? v : SLOT_SELECTED, i -> i.slot < 0 ? null : i.slot)
                .documentation("Loadout slot this button presses; omit for whichever slot is selected.").add()
                .append(new KeyedCodec<>("Select", Codec.BOOLEAN), (i, v) -> i.select = v == null || v,
                    i -> i.select ? null : Boolean.FALSE)
                .documentation("Whether pressing this slot also focuses it, so slotless buttons follow; default true. "
                    + "Set false on a fixed-ROLE bar, where a role key must fire in place instead of stealing the "
                    + "selection the slotless buttons read.").add()
                .append(new KeyedCodec<>("FailOnMiss", Codec.BOOLEAN), (i, v) -> i.failOnMiss = v != null && v,
                    i -> i.failOnMiss ? Boolean.TRUE : null)
                .documentation("Run the Failed branch when nothing was bound to this press — an unselected or empty slot, "
                    + "or a button no move claims. A cast the gates refused never takes it. Default false. "
                    + "The Failed branch may hold an INSTANT interaction only; a Cast there never runs, "
                    + "because the client never predicted the jump and the server waits forever for its "
                    + "sync data. Use Fallback to send a missed press to another cast.").add()
                .append(new KeyedCodec<>("Chord", Chord.CODEC), (i, v) -> i.chord = v, i -> i.chord)
                .documentation("Where this key points while a MODIFIER key is held — another Bar (or Bars) and "
                    + "Slot, decided at the press and held for the length of it. What makes four slot keys "
                    + "reach eight bars' worth of abilities. While the modifier is down the chord wins "
                    + "outright, so a press over an empty utility slot is a silent miss rather than the "
                    + "technique the same key would otherwise have cast.").add()
                .append(new KeyedCodec<>("Fallback", Fallback.CODEC), (i, v) -> i.fallback = v, i -> i.fallback)
                .documentation("Where a press that addressed nothing goes instead — a Bar and Slot, or a fixed "
                    + "Ability — resolved in this same operation rather than through a Failed jump.").add()
                // Interned at decode so an interaction asset loading before any ability names the same
                // button id the move bind tables index by.
                .append(new KeyedCodec<>("Input", Codec.STRING),
                    (i, v) -> i.input = Inputs.intern(v),
                    i -> i.input == Inputs.NONE ? null : Inputs.name(i.input))
                .documentation("Which button this is — Primary, Secondary, Use, Pick. Selects among the ability's moves.").add()
                .append(new KeyedCodec<>("Direction", Codec.STRING),
                    (i, v) -> i.direction = parseDirection(v),
                    i -> i.direction == null ? null : i.direction.name())
                .documentation("The direction this press carried — None, Forward, Back, Left, Right, ForwardLeft, "
                    + "ForwardRight, BackLeft, BackRight — for a Cast sitting on one branch of a MovementCondition. "
                    + "That fork has already asked the CLIENT which way it is being told to go, so naming the branch "
                    + "here hands the cast the player's input rather than the velocity fallback, which lags a press "
                    + "made while the previous launch is still decaying. Omit on every button that does not fork.").add()
                .<Float>append(new KeyedCodec<>("HoldToCast", Codec.FLOAT),
                    (i, v) -> i.holdToCast = v != null && v > 0.0f ? v : 0.0f,
                    i -> i.holdToCast > 0.0f ? i.holdToCast : null)
                .documentation("Seconds a SLOT key must be held before a move that only answers a hold — a channel, or a "
                    + "charge that hangs at its top — may start. A shorter press moves the selection instead: onto the "
                    + "slot, or off it when the cursor was already there. Moves that answer a tap are unaffected and "
                    + "still fire on contact. Default 0, which is off. Keep it under the gesture repeat window so a "
                    + "double tap still reads as two taps.").add()
                .build();
    }
}
