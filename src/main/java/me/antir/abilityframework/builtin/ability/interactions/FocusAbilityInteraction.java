package me.antir.abilityframework.builtin.ability.interactions;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionState;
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
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.input.InputState;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.program.MoveBinds;
import me.antir.abilityframework.builtin.ability.data.program.MovePage;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutBar;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * The two-stage cast button: press once to open a technique's page, press again to run one of its
 * moves. An alternative to {@link CastAbilityInteraction}; a kit uses one or the other. It frees the
 * slot keys for moves, so a move that had to be a gesture can be a key.
 *
 * <pre>
 * // four keys: each opens its own slot, and presses its own page position once one is open
 * { "Type": "Focus", "Slot": 0, "Input": "Ability1" }
 * { "Type": "Focus", "Slot": 1, "Input": "Ability2" }
 * { "Type": "Focus", "Slot": 2, "Input": "Ability3" }
 * { "Type": "Focus", "Slot": 3, "Input": "Use" }
 * // the mouse: no Slot, never opens; presses page position 4 or the technique's own Primary move
 * { "Type": "Focus", "Key": 4, "Input": "Primary" }
 * </pre>
 *
 * <ul>
 * <li>Nothing open: a slot key opens its slot (moves the cursor, casts nothing).</li>
 * <li>Page open, another key: runs that key's page move on contact.</li>
 * <li>Page open, the opening key: a tap closes (the only free key for an exit); a hold or double tap
 *     runs its page move. The close is instant; a second press inside the repeat window re-opens and
 *     presses ({@code InputState}'s close memory).</li>
 * <li>A page press names its move index, so {@code MoveResolve} skips the bind table; the page is the
 *     ability's declared moves in file order.</li>
 * <li>A key with no {@code Slot} (the mouse): the technique's own bind for that button wins, else the
 *     key's {@code Key} position. With nothing open it addresses the selected slot through the bind
 *     table, a strict superset of the {@code Cast} root.</li>
 * <li>Gates, cooldowns, costs and holds are the same {@code CastRequest} path as the one-stage kit.</li>
 * </ul>
 */
public class FocusAbilityInteraction extends ChargingInteraction
{
    public static final BuilderCodec<FocusAbilityInteraction> CODEC;

    /** {@code Key} unauthored: the page position is the slot number, so key 1 opens and presses one. */
    private static final int KEY_FROM_SLOT = -1;

    /** {@code Slot} unauthored: this key presses an open page but can never open one. */
    private static final int NO_SLOT = -1;

    @Nullable
    private String bar;

    /**
     * Which loadout slot this key opens, or {@link #NO_SLOT} for a press-only key (the mouse), which
     * must author its own {@code Key}.
     */
    private int slot = NO_SLOT;

    /** Which page position it PRESSES once something is open. Defaults to {@link #slot}. */
    private int key = KEY_FROM_SLOT;

    /** Which button this is, interned. The close gesture is keyed on it. */
    private int input = Inputs.NONE;

    /**
     * Seconds the opening key must be held before its own page move starts; other keys fire on contact.
     * Unlike {@code CastAbilityInteraction.HoldToCast} this is about the key (its tap means close), not
     * whether the move wants a hold.
     */
    private float holdToCast = 0.25f;

    /** Seconds a second press of the closing key still counts as a double tap (the gesture default). */
    private float repeatSeconds = 0.4f;

    /** Whether opening also moves the loadout cursor, so the mouse buttons follow. */
    private boolean select = true;

    /** The press in progress, in the instance store because the interaction is shared asset config. */
    private static final MetaKey<Press> PRESS = Interaction.META_REGISTRY.registerMetaObject(i -> null);

    private static final class Press
    {
        /**
         * The bar the open page belongs to, named explicitly: Pick can move focus after the page opened,
         * and a cast resolved against the focused bar would run the other bar's slot.
         */
        private final String bar;
        /** The loadout slot the page belongs to; holds and releases address it. */
        private final int slot;
        private final int move;
        /** Set once a cast was raised, after which this is an ordinary hold. */
        private boolean casting;
        /** Whether a tap of this press closes the page: only on the opening key. */
        private final boolean closes;
        /**
         * Whether the press goes through the bind table instead of naming {@link #move} (a mouse button
         * the technique binds). Latched at the press so a stance change mid-hold cannot alter it.
         */
        private final boolean byBind;

        private Press(String bar, int slot, int move, boolean closes, boolean byBind)
        {
            this.bar = bar;
            this.slot = slot;
            this.move = move;
            this.closes = closes;
            this.byBind = byBind;
        }
    }

    public FocusAbilityInteraction()
    {
        // Same engine defaults CastAbilityInteraction turns off, for the same reasons.
        this.displayProgress = false;
        this.cancelOnOtherClick = false;
    }

    @Override
    protected void tick0(boolean firstRun, float time, @Nonnull InteractionType type,
                         @Nonnull InteractionContext context, @Nonnull CooldownHandler cooldownHandler)
    {
        super.tick0(firstRun, time, type, context, cooldownHandler);

        Ref<EntityStore> entity = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (entity == null || !entity.isValid() || commandBuffer == null) return;

        // Echo guard: a key already down when its binding changed must not open a page (see InputState).
        if (InputState.blocked(context, commandBuffer, entity, type))
        {
            AbilityInteractions.fail(context);
            return;
        }

        boolean cancelled = AbilityInteractions.cancelled(context);
        boolean over = cancelled || context.getState().state == InteractionState.Finished;

        if (firstRun)
        {
            context.getInstanceStore().removeMetaObject(PRESS);
            // The client refusing the press on its first tick.
            if (cancelled) return;
            begin(entity, commandBuffer, context, !over);
            return;
        }

        Press press = context.getInstanceStore().getMetaObject(PRESS);
        if (press == null) return;

        if (!press.casting)
        {
            if (over) finishShortPress(entity, commandBuffer, context, press, cancelled);
            else if (time >= this.holdToCast) commit(entity, commandBuffer, context, press);
            return;
        }

        // Matched by button as well as slot: a page key and the mouse address the same slot
        // (AbilityCast#button).
        if (over) AbilitySystems.release(commandBuffer, entity, press.slot, this.input, cancelled);
        else AbilitySystems.hold(commandBuffer, entity, press.slot, this.input, AbilityInteractions.tick(commandBuffer));
    }

    /**
     * Decides which of the three readings this press is, and starts it.
     *
     * @param held whether the button is still down; false for a press that finished inside the tick
     */
    private void begin(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                       InteractionContext context, boolean held)
    {
        long tick = AbilityInteractions.tick(commandBuffer);
        InputState focus = PendingAttach.attach(commandBuffer, entity, InputState.getComponentType(),
            InputState::new, tick);
        if (focus == null) return;

        String barName = resolveBar(entity, commandBuffer);

        // The tail of a double tap on the key that just closed the page: restore it and fall through as
        // an ordinary page press.
        if (!focus.isOpen() && focus.isReopen(this.input, tick, repeatTicks(commandBuffer)))
        {
            focus.reopen(tick);
            markDirty(entity, commandBuffer);
        }
        // Any other key spends the close memory, so a much later press cannot resurrect the page.
        else if (!focus.isOpen()) focus.forgetClose();

        if (!focus.isOpen())
        {
            // A press-only key never opens a page; it addresses the bar's selection like the
            // one-stage mouse.
            if (this.slot == NO_SLOT)
            {
                pressSelected(entity, commandBuffer, context, barName, held);
                return;
            }
            open(entity, commandBuffer, focus, barName, tick);
            return;
        }

        // A page over a bar since cycled (Pick moves focus) or a slot since re-equipped describes
        // something the player is not looking at: close it and open this key's slot instead.
        AbilityKey ability = abilityAt(entity, commandBuffer, focus.bar(), focus.slot());
        if (ability.isNone() || !focus.isOpen(barName, focus.slot(), ability))
        {
            focus.close(tick);
            focus.forgetClose();
            if (this.slot == NO_SLOT) return;
            open(entity, commandBuffer, focus, barName, tick);
            return;
        }

        press(entity, commandBuffer, context, focus, ability, held, tick);
    }

    /**
     * Stage one: the page opens, the cursor moves, and nothing casts, so a player can look at a move
     * set without committing to it.
     */
    private void open(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer, InputState focus,
                      @Nullable String barName, long tick)
    {
        AbilityKey ability = abilityAt(entity, commandBuffer, barName, this.slot);
        // Empty slot: silent rather than failed.
        if (ability.isNone()) return;

        if (this.select) AbilityApi.select(commandBuffer, entity, barName, this.slot);
        focus.open(barName, this.slot, ability, this.input, tick);
        markDirty(entity, commandBuffer);
    }

    /**
     * Stages two and three: a press against an open page. A key that did not open the page casts on
     * contact; the opening key must stay down to show it is not the exit.
     */
    private void press(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                       InteractionContext context, InputState focus, AbilityKey ability, boolean held, long tick)
    {
        boolean closes = this.input != Inputs.NONE && this.input == focus.openedBy();

        // Only a press-only key (the mouse) asks whether the technique binds its button; if so the
        // authored bind wins and the page position is not consulted.
        boolean byBind = this.slot == NO_SLOT && bindsInput(entity, commandBuffer, ability);
        int move = byBind ? -1 : pageMove(entity, commandBuffer, ability);

        // Nothing on this position and no bind: the opening key still has its exit; any other key is
        // an unbound press and stays silent.
        if (move < 0 && !byBind && !closes) return;

        Press press = new Press(focus.bar(), focus.slot(), move, closes, byBind);
        context.getInstanceStore().putMetaObject(PRESS, press);

        if (!closes)
        {
            cast(entity, commandBuffer, context, press, held);
            return;
        }

        // Pressed and released inside one tick: settle the shortest tap here.
        if (!held) finishShortPress(entity, commandBuffer, context, press, false);
    }

    /**
     * The opening key came back up. Short means close; the client may have seen a hold the server's
     * clock had not reached yet, in which case the move runs.
     */
    private void finishShortPress(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                                  InteractionContext context, Press press, boolean cancelled)
    {
        // The client's charge value is the better measure: the threshold may fall between server ticks.
        if (!cancelled && (press.move >= 0 || press.byBind) && context.getClientState().chargeValue >= this.holdToCast)
        {
            cast(entity, commandBuffer, context, press, false);
            return;
        }

        // A press the client abandoned closes nothing.
        if (cancelled || !press.closes) return;
        close(entity, commandBuffer);
    }

    /** The hold landed: the move the tap was refused runs now, with the button still down. */
    private void commit(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                        InteractionContext context, Press press)
    {
        if (press.move < 0) return;
        cast(entity, commandBuffer, context, press, true);
    }

    /**
     * Raises the page press. The slot is still carried: {@code LoadoutResolve} turns it into the
     * ability and later holds and releases address it.
     */
    private void cast(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                      InteractionContext context, Press press, boolean held)
    {
        press.casting = true;

        CastRequest request = new CastRequest(commandBuffer.getStore(), commandBuffer, entity,
            "Input", CastRequest.Purpose.ACTIVATE);
        request.setSlot(press.slot)
            // For a page press the input is informational (setMoveIndex picks the move); for a bind
            // press it is the whole question.
            .setInput(this.input)
            .setButton(this.input)
            .setInputHeld(held)
            .setDirection(AbilityInteractions.direction(context, commandBuffer, entity));

        // Naming the move makes this a page press: MoveResolve steps aside and the bind table never
        // sees it. Unset for a bind press, which resolves like the one-stage mouse.
        if (!press.byBind) request.setMoveIndex(press.move);

        // The page's own bar (see Press.bar), falling back to the authored bar, then focus.
        String bar = press.bar != null && !press.bar.isEmpty() ? press.bar : this.bar;
        if (bar != null && !bar.isEmpty()) request.setBar(bar);

        AbilitySystems.activate(request);
    }

    /** Puts the page down and hands the cursor back with it. */
    private void close(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer)
    {
        long tick = AbilityInteractions.tick(commandBuffer);
        ComponentType<EntityStore, InputState> type = InputState.getComponentType();
        InputState focus = type != null ? commandBuffer.getComponent(entity, type) : null;
        if (focus == null || !focus.isOpen()) return;

        String barName = focus.bar();
        focus.close(tick);
        if (this.select) AbilityApi.deselect(commandBuffer, entity, barName);
        markDirty(entity, commandBuffer);
    }

    // ======================== READS ========================
    /** The page position this key presses: the authored one, or the slot it opens. */
    private int keyIndex() {
        return this.key >= 0 ? this.key : this.slot;
    }

    /**
     * The move this key's page position holds, or -1. Built fresh because the page follows the
     * ability's stance.
     */
    private int pageMove(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer, AbilityKey ability)
    {
        int index = keyIndex();
        if (index < 0 || index >= MovePage.KEYS) return -1;

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(commandBuffer, entity, ability);
        if (compiled == null) return -1;

        int state = AbilityStates.of(commandBuffer, entity, ability, compiled.states());
        MovePage page = MovePage.of(commandBuffer, entity, compiled, AbilityStates.bit(state));
        return page.moveAt(index);
    }

    /**
     * A press-only key with no page open: address the bar's selected slot through the bind table, as
     * the one-stage mouse does. Nothing selected is silent.
     */
    private void pressSelected(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                               InteractionContext context, @Nullable String barName, boolean held)
    {
        int selected = AbilityApi.selectedSlot(commandBuffer, entity, barName);
        if (selected < 0) return;

        Press press = new Press(barName, selected, -1, false, true);
        context.getInstanceStore().putMetaObject(PRESS, press);
        cast(entity, commandBuffer, context, press, held);
    }

    /**
     * Whether the open technique binds a move to this button in its current stance (per press, since
     * stance changes it). Same reachability test as {@link MovePage}, so the readout's tiles and what
     * the buttons run cannot disagree.
     */
    private boolean bindsInput(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer, AbilityKey ability)
    {
        if (this.input == Inputs.NONE) return false;

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(commandBuffer, entity, ability);
        if (compiled == null) return false;

        MoveBinds binds = compiled.binds();
        // Cheap probe first: the common case binds this button in no stance.
        if (binds == null || !binds.binds(this.input)) return false;

        int state = AbilityStates.of(commandBuffer, entity, ability, compiled.states());
        long stateBit = AbilityStates.bit(state);
        long unlocked = unlockedMoves(commandBuffer, entity, ability);

        int rows = binds.rowCount();
        for (int row = 0; row < rows; row++)
        {
            if (binds.inputAt(row) == this.input && binds.reachable(row, stateBit, unlocked)) return true;
        }
        return false;
    }

    /** The caster's unlock mask for an ability, or {@link MoveBinds#NOTHING_UNLOCKED}. */
    private static long unlockedMoves(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity,
                                      AbilityKey ability)
    {
        AbilityStorageComponent storage = commandBuffer.getComponent(entity, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        return row != null ? row.unlockedMoves() : MoveBinds.NOTHING_UNLOCKED;
    }

    /** The bar this key addresses: the authored one, or whichever is focused. */
    @Nullable
    private String resolveBar(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer)
    {
        if (this.bar != null && !this.bar.isEmpty()) return this.bar;
        AbilityLoadoutComponent loadout = commandBuffer.getComponent(entity, AbilityLoadoutComponent.getComponentType());
        LoadoutBar active = loadout != null ? loadout.activeBar() : null;
        return active != null ? active.name() : null;
    }

    /** What is in a bar's slot, or {@link AbilityKey#NONE} when empty or there is no loadout. */
    private static AbilityKey abilityAt(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer,
                                        @Nullable String barName, int slot)
    {
        AbilityLoadoutComponent loadout = commandBuffer.getComponent(entity, AbilityLoadoutComponent.getComponentType());
        if (loadout == null || slot < 0) return AbilityKey.NONE;
        return loadout.keyAt(barName, slot);
    }

    /**
     * Marks the loadout dirty so the HUD repaints; opening or closing a page changes what every tile
     * describes, and the HUD's full repaint is driven by that flag.
     */
    private static void markDirty(Ref<EntityStore> entity, CommandBuffer<EntityStore> commandBuffer)
    {
        AbilityLoadoutComponent loadout = commandBuffer.getComponent(entity, AbilityLoadoutComponent.getComponentType());
        if (loadout != null) loadout.markDirty();
    }

    private long repeatTicks(CommandBuffer<EntityStore> commandBuffer)
    {
        return Math.max(1L, (long) Math.ceil(this.repeatSeconds * AbilityInteractions.tps(commandBuffer)));
    }

    static
    {
        CODEC = BuilderCodec.builder(FocusAbilityInteraction.class, FocusAbilityInteraction::new, ChargingInteraction.CODEC)
                .append(new KeyedCodec<>("Bar", Codec.STRING), (i, v) -> i.bar = v, i -> i.bar)
                .documentation("Bar to open a slot of; omit for whichever bar is focused.").add()
                .<Integer>append(new KeyedCodec<>("Slot", Codec.INTEGER),
                    (i, v) -> i.slot = v != null && v >= 0 ? v : NO_SLOT,
                    i -> i.slot < 0 ? null : i.slot)
                .documentation("Loadout slot this key OPENS when nothing is open. Omit for a key that can only "
                    + "PRESS an already-open page — the mouse buttons, which have no technique slot of their "
                    + "own; such a key must author its own Key.").add()
                .<Integer>append(new KeyedCodec<>("Key", Codec.INTEGER),
                    (i, v) -> i.key = v != null && v >= 0 ? v : KEY_FROM_SLOT,
                    i -> i.key < 0 ? null : i.key)
                .documentation("Which position of the open page this key PRESSES. Defaults to Slot, so key 1 "
                    + "opens slot 1 and presses the first move.").add()
                .append(new KeyedCodec<>("Input", Codec.STRING),
                    (i, v) -> i.input = Inputs.intern(v),
                    i -> i.input == Inputs.NONE ? null : Inputs.name(i.input))
                .documentation("Which button this is. What the close gesture is keyed on, so every Focus key on "
                    + "one item must name a different one.").add()
                .<Float>append(new KeyedCodec<>("HoldToCast", Codec.FLOAT),
                    (i, v) -> i.holdToCast = v != null && v > 0.0f ? v : 0.0f,
                    i -> i.holdToCast)
                .documentation("Seconds the key that OPENED the page must be held before its own move runs; a "
                    + "shorter press closes the page instead. Every other key ignores this and fires on "
                    + "contact. Default 0.25.").add()
                .<Float>append(new KeyedCodec<>("RepeatSeconds", Codec.FLOAT),
                    (i, v) -> i.repeatSeconds = v != null && v > 0.0f ? v : 0.4f,
                    i -> i.repeatSeconds)
                .documentation("How long after a close a second press of the same key still reads as a double tap "
                    + "— which re-opens the page and runs that key's move. Default 0.4.").add()
                .append(new KeyedCodec<>("Select", Codec.BOOLEAN), (i, v) -> i.select = v == null || v,
                    i -> i.select ? null : Boolean.FALSE)
                .documentation("Whether opening also moves the loadout cursor, so the slotless mouse buttons "
                    + "address the opened ability; default true.").add()
                .build();
    }
}
