package me.antir.abilityframework.builtin.radial.interaction;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.MovementStates;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.ChargingInteraction;
import me.antir.abilityframework.builtin.radial.RadialHolds;
import me.antir.abilityframework.builtin.radial.ui.RadialPage;
import me.antir.abilityframework.util.PageUtil;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.floats.Float2ObjectOpenHashMap;

import javax.annotation.Nonnull;

/**
 * Hold a key to open a wheel; release to close it. The shape every radial interaction wants, in one
 * place — a subclass says only WHICH wheel.
 *
 * <p>Riding the engine's {@link ChargingInteraction} is what makes the hold work at all. The charge
 * bar is hidden and the ceiling exists purely so the CLIENT enters hold mode: without a
 * {@code Next} threshold every press finishes instantly, and the thresholds are the part that
 * actually reaches the client ({@code chargedNext}) — the server-only {@code highestChargeValue}
 * never does. {@code allowIndefiniteHold} then lets the player keep the wheel up as long as they
 * like.
 *
 * <p>The two hold-to-open interactions that existed before were ninety near-identical lines each,
 * differing in one method call and one failure message. Both of those are now hooks.
 */
public abstract class HoldRadialInteraction extends ChargingInteraction
{
    /**
     * The bundled do-nothing interaction the synthetic hold ceiling points at, so reaching the
     * ceiling runs nothing. Ships in the framework's own asset pack, which every sub-plugin sees.
     */
    protected static final String NOOP_ASSET_ID = "AAF_Noop";

    protected float maxHoldSeconds = 5.0f;

    /**
     * How long the key must be down before the wheel appears; {@code 0} opens it on the press.
     *
     * <p>What turns one key into two gestures. Under this the press never opened a wheel at all and
     * is handed to {@link #onTap} — a cycle, a toggle, whatever the short press means — and over it
     * the wheel comes up and the release is a choice. The wheel is NOT opened and then closed again
     * for a tap, which is the obvious implementation and the wrong one: a wheel that flashes on every
     * tap of a key reads as the menu being broken.
     *
     * <p>Left at zero the behaviour is exactly what it was before this existed.
     */
    protected float tapSeconds;

    /**
     * Whether letting go PICKS what the cursor is on rather than merely closing.
     *
     * <p>For a wheel that is held rather than clicked through: the whole gesture is one press, and
     * the release is the decision. Off by default, because the ordinary cast wheel is clicked and a
     * release that also picked would fire whatever the cursor happened to be resting on when the
     * player let go of a key they were only holding to look.
     */
    protected boolean commitOnRelease;

    /**
     * Whether THIS press has put a wheel up, so the release knows which of the two gestures it ends.
     *
     * <p>In the instance store rather than in a field, because an interaction is shared asset config
     * across every entity holding the item — a field here would be one flag for the whole server, and
     * two players holding the same key would each see the other's.
     */
    private static final MetaKey<Boolean> OPENED = Interaction.META_REGISTRY.registerMetaObject(i -> null);

    /**
     * Whether the wheel outlives the hold that opened it.
     *
     * <p>False — the default — is the CAST wheel: pick a slice, it fires, the key comes up and the
     * menu goes with it, so the whole gesture is one press. True is the CONFIGURATOR: a wheel whose
     * slices arm a stance or flip a toggle is something you click THROUGH, and several of those
     * clicks are one decision — flip a stance, see it took, flip it back. Closing on release would
     * charge a fresh hold to every click after the first, which is the difference between a menu and
     * a modifier key.
     *
     * <p>A page left standing is dismissed the ordinary way, by the player. Nothing here has to
     * remember it: {@code CustomPageLifetime.CanDismiss} is what the page was opened with.
     */
    protected boolean keepOpen;

    /**
     * Whether opening this wheel props up whatever the player was already holding.
     *
     * <p>For a wheel opened DURING something — a mode picker reached while a channel is being held,
     * a stance wheel under a drawn bow. The same cursor grab that lets the player point at a slice is
     * what makes the client let go of every other button, so without this the thing they opened the
     * menu to configure ends underneath them.
     *
     * <p>Off by default, because a wheel opened from standing has nothing to protect and freezing a
     * hold that does not exist is a deadline waiting to strand one. The freeze itself belongs to
     * whoever owns holds in this build — see {@link RadialHolds}, which is a no-op when nobody does.
     */
    protected boolean holdCast;

    protected HoldRadialInteraction()
    {
        // No charge bar for a radial: the hold is a modifier key, not a wind-up.
        displayProgress = false;
    }

    /** Call from a subclass codec's {@code afterDecode} — it is what puts the client into hold mode. */
    protected void installHoldCeiling()
    {
        if ((next == null || next.isEmpty()) && maxHoldSeconds > 0.0f)
        {
            next = new Float2ObjectOpenHashMap<>();
            next.put(maxHoldSeconds, NOOP_ASSET_ID);
            sortedKeys = new float[] {maxHoldSeconds};
            highestChargeValue = maxHoldSeconds;
        }
        allowIndefiniteHold = true;
    }

    @Override
    protected void tick0(boolean firstRun, float time, InteractionType type,
                         InteractionContext context, CooldownHandler cooldownHandler)
    {
        // chargeValue: -1 = still holding, -2 = canceled, >= 0 = released after that many seconds.
        float chargeValue = context.getClientState().chargeValue;
        super.tick0(firstRun, time, type, context, cooldownHandler);

        Ref<EntityStore> caster = context.getEntity();
        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        if (caster == null || !caster.isValid() || commandBuffer == null) return;

        Store<EntityStore> store = commandBuffer.getStore();
        if (firstRun)
        {
            // The engine reuses the chain entry, so whatever the last press of this root left has to
            // go before this one can read the absence of the flag as "no wheel up yet".
            context.getInstanceStore().removeMetaObject(OPENED);

            // With no tap window the press IS the open, which is what this interaction has always
            // done. With one, the press commits to nothing and the wheel waits for the finger.
            if (this.tapSeconds <= 0.0f) open(context, store, caster, commandBuffer);
            return;
        }

        boolean cancelled = chargeValue == -2.0f;
        boolean released = cancelled
            || (chargeValue >= 0.0f && context.getState().state == InteractionState.Finished);

        if (!released)
        {
            // Still down. The wheel arrives the moment the hold outlasts the tap window, and only
            // once — open() records that it did.
            if (this.tapSeconds > 0.0f && time >= this.tapSeconds && !isOpen(context))
                open(context, store, caster, commandBuffer);
            return;
        }

        if (!isOpen(context))
        {
            // Never got as far as a wheel, so this was the short press. A CANCEL is not a tap: the
            // client refusing the press is not the player making one.
            if (!cancelled && this.tapSeconds > 0.0f) onTap(store, caster, commandBuffer);
            return;
        }

        if (keepOpen) return;

        // The client's own duration, never the server's tick count: a release that beat the window
        // can still arrive already let go, and treating the tick as the authority on how long a
        // button was down is the standing trap in this engine's input path.
        if (this.commitOnRelease && !cancelled && Math.max(time, chargeValue) >= this.tapSeconds
            && commitHovered(store, caster, commandBuffer))
        {
            // commitHovered closes the page itself, on the same rule a click follows: an action that
            // opens a page of its own must not have this wheel torn down on top of it.
            return;
        }

        // Through PageUtil, never setPage alone: a wheel taken down that way leaves the player's
        // acknowledgement count one too high, and from then on every click on every page they open
        // is dropped. See PageUtil#closeCustomPage.
        PageUtil.closeCustomPage(caster, store);
    }

    /** Puts the wheel up, or fails the interaction with {@link #emptyMessage} when it had nothing. */
    private void open(@Nonnull InteractionContext context, @Nonnull Store<EntityStore> store,
                      @Nonnull Ref<EntityStore> caster, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        if (openWheel(store, caster, commandBuffer))
        {
            context.getInstanceStore().putMetaObject(OPENED, Boolean.TRUE);

            // THE SAME CURSOR GRAB THAT ENDED THIS PRESS ALSO ENDS WHATEVER ELSE WAS BEING HELD. The
            // player has not let go of anything as far as they are concerned; the client has simply
            // stopped saying so. Done here rather than by the sweep so the very first tick after the
            // page opens is already covered — the ability runner's hold grace is two ticks, and a
            // sweep that had to notice the page first would be racing it.
            //
            // The menu id is read off the page that just opened rather than passed down, so a
            // subclass that opens a wheel of its own never has to say which one it was.
            if (this.holdCast) RadialHolds.begin(store, caster, commandBuffer, "");
            return;
        }

        PlayerRef player = commandBuffer.getComponent(caster, PlayerRef.getComponentType());
        String message = emptyMessage();
        if (player != null && !message.isEmpty()) player.sendMessage(Message.raw(message));
        context.getState().state = InteractionState.Failed;
    }

    private static boolean isOpen(@Nonnull InteractionContext context) {
        return Boolean.TRUE.equals(context.getInstanceStore().getMetaObject(OPENED));
    }

    /**
     * Picks whatever the cursor is on and closes, for a wheel opened with {@link #commitOnRelease}.
     *
     * @return whether a slice was run, false when the page is gone or the cursor was over nothing
     */
    private static boolean commitHovered(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> caster,
                                        @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        RadialPage page = RadialPage.openFor(store, caster);
        // The BUFFER as the writer: this runs inside the interaction tick, so a slice that writes a
        // component must not reach for the store. Reads still go through the store, which is current.
        return page != null && page.commitHovered(caster, store, commandBuffer);
    }

    /**
     * What a press shorter than {@link #tapSeconds} means. Nothing by default.
     *
     * <p>The counterpart to {@link #openWheel}: one key, two gestures, and the subclass says what the
     * quick one does. Runs on the RELEASE rather than on the press, because that is the first moment
     * anybody knows it was a tap.
     */
    protected void onTap(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> caster,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer) {
    }

    /**
     * Whether the player is crouching — for a subclass whose tap means one thing standing and the
     * reverse crouched.
     *
     * <p>The POSTURE rather than the key, and forced crouching counts, which is the same reading
     * every other crouch gate in the framework gives: a player who is crouched gets the same answer
     * here as they do everywhere else.
     *
     * <p>Read at the RELEASE rather than at the press, because that is where a tap is recognised at
     * all — and it is the honest reading anyway. Somebody who crouches mid-press has changed their
     * mind about the direction, and the only thing they have done since is let go.
     */
    protected static boolean sneaking(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> caster)
    {
        MovementStatesComponent component =
            store.getComponent(caster, MovementStatesComponent.getComponentType());
        MovementStates states = component != null ? component.getMovementStates() : null;
        return states != null && (states.crouching || states.forcedCrouching);
    }

    /**
     * Opens this interaction's wheel.
     *
     * @return false when there was nothing to show, which fails the interaction and sends
     *         {@link #emptyMessage} — an empty wheel is worse than no wheel
     */
    protected abstract boolean openWheel(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> caster);

    /**
     * The same, for a subclass that needs to WRITE something as the wheel goes up.
     *
     * <p>Defaults to {@link #openWheel}, so a wheel that only reads never sees the difference. It
     * exists because this runs inside the interaction tick, which is inside the store's own
     * processing: reading a component off the store there is fine and ATTACHING one is not, so a
     * subclass that marks the entity has to be handed the buffer rather than reach for the store.
     */
    protected boolean openWheel(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> caster,
                                @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        return openWheel(store, caster);
    }

    /** What the player is told when the wheel had nothing in it. Empty says nothing at all. */
    @Nonnull
    protected String emptyMessage() {
        return "";
    }
}
