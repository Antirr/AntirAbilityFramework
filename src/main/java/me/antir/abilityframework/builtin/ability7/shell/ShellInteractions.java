package me.antir.abilityframework.builtin.ability7.shell;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.EmptyExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.ChargingDelay;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.protocol.MovementDirection;
import com.hypixel.hytale.protocol.MovementStates;
import com.hypixel.hytale.protocol.WaitForDataFrom;
import com.hypixel.hytale.server.core.entity.InteractionChain;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.InteractionCameraSettings;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.InteractionEffects;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInteraction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.ChainingInteraction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.ChargingInteraction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.MovementConditionInteraction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.BreakBlockInteraction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.UseBlockInteraction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.UseEntityInteraction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.none.ConditionInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.floats.Float2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.api.CastRefused;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;
import org.bson.BsonBoolean;
import org.bson.BsonDocument;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * The verbs of the generated shell (D1). The client runs each as the built-in type its packet says
 * (a {@code Simple}, a {@code Charging}, a {@code Condition}); the server observes and decides. None of
 * them ever decides gameplay on the client's word: the server can always end the cast.
 *
 * <p><b>No verb names an ability or a move.</b> A gate carries only its place in its key's candidate
 * list and reads the player's own binding table ({@link CastState#keyMoves}, written by the binder) to
 * learn which move it is; every step after the gate finds its cast by the chain it runs in. So the
 * same interactions serve every ability, level and player whose chains look the same.
 *
 * <p>Everything here is constructed in Java by {@link ShellCompiler}, never authored. The codecs exist
 * only so the asset store can round-trip them.
 */
public final class ShellInteractions
{
    private ShellInteractions() {}

    /**
     * Effects carrying one animation (an item animation set and clip, as a native charge does) and
     * optionally a world sound; null for none. The client holds the clip for as long as the step runs,
     * which a server-played clip cannot do. {@code clear}: stop it when the step ends.
     */
    @Nullable
    static InteractionEffects effects(@Nullable CompiledMove.Anim animation, @Nullable String sound, boolean clear) {
        return effects(animation, sound, null, clear);
    }

    /** As above, plus a native camera effect ({@code CameraEffect} asset id), as a weapon swing shakes the view. */
    @Nullable
    static InteractionEffects effects(@Nullable CompiledMove.Anim animation, @Nullable String sound, @Nullable String cameraEffect, boolean clear)
    {
        if (animation == null && sound == null && cameraEffect == null) return null;
        return new InteractionEffects()
        {
            {
                if (animation != null)
                {
                    this.itemPlayerAnimationsId = animation.set();
                    this.itemAnimationId = animation.id();
                    this.clearAnimationOnFinish = clear;
                }
                this.worldSoundEventId = sound;
                this.cameraEffectId = cameraEffect;
                this.processConfig();
            }
        };
    }

    /** What every verb needs: the entity, its buffer, its cast state and its ability set. */
    abstract static class Verb extends SimpleInstantInteraction
    {
        protected Verb() {}

        protected Verb(String id, @Nullable String next, @Nullable String failed, @Nullable InteractionEffects effects, float runTime)
        {
            super(id);
            this.next = next;
            this.failed = failed;
            if (effects != null) this.effects = effects;
            this.runTime = runTime;
        }

        @Override
        protected final void firstRun(@Nonnull InteractionType type, @Nonnull InteractionContext context, @Nonnull CooldownHandler cooldownHandler)
        {
            Ref<EntityStore> ref = context.getEntity();
            CommandBuffer<EntityStore> cb = context.getCommandBuffer();
            if (ref == null || !ref.isValid() || cb == null) return;
            AbilitySet set = cb.getComponent(ref, Ability7.abilitySetType());
            CastState cast = cb.getComponent(ref, Ability7.castStateType());
            if (set == null || cast == null)
            {
                fail(context);
                return;
            }
            run(context, type, cb.getStore(), cb, ref, set, cast);
        }

        protected abstract void run(InteractionContext context, InteractionType type, Store<EntityStore> store, CommandBuffer<EntityStore> cb,
                                    Ref<EntityStore> ref, AbilitySet set, CastState cast);

        protected static void fail(InteractionContext context) {
            context.getState().state = InteractionState.Failed;
        }

        protected static int chainId(InteractionContext context)
        {
            InteractionChain chain = context.getChain();
            return chain != null ? chain.getChainId() : -1;
        }

        /** The lane this chain drives, or -1. */
        protected static int laneOf(InteractionContext context, CastState cast)
        {
            int chain = chainId(context);
            if (chain < 0) return -1;
            for (int l = 0; l < CastState.LANES; l++)
            {
                if (!cast.lane(l).idle() && cast.lane(l).chainId == chain) return l;
            }
            return -1;
        }

        protected static void cancelChain(InteractionContext context)
        {
            InteractionChain chain = context.getChain();
            if (chain != null) context.getInteractionManager().cancelChains(chain);
        }

        @Nonnull
        @Override
        public WaitForDataFrom getWaitForDataFrom() {
            return WaitForDataFrom.None;
        }
    }

    // ======================== GATE ========================
    /**
     * The press: candidate {@code index} of this key. Reads which move that is from the player's binding
     * table. With {@code waits}, the move has conditions only the server can judge (AirTime, a status):
     * the client waits one round trip here and a false condition falls through to the next candidate.
     * A refused press cancels the chain on both sides.
     */
    public static final class Gate extends Verb
    {
        public static final BuilderCodec<Gate> CODEC = BuilderCodec.builder(Gate.class, Gate::new, SimpleInstantInteraction.CODEC)
            .append(new KeyedCodec<>("Index", Codec.INTEGER), (i, v) -> i.index = v, i -> i.index).add()
            .append(new KeyedCodec<>("Waits", Codec.BOOLEAN), (i, v) -> i.waits = v, i -> i.waits).add()
            .append(new KeyedCodec<>("Lead", Codec.INTEGER), (i, v) -> i.lead = v, i -> i.lead).add()
            .build();

        int index;
        boolean waits;
        /** Ticks a slot key's commit hold spent before this gate: a charge it presses is dated that far back. */
        int lead;

        public Gate() {}

        Gate(String id, int index, boolean waits, String next, @Nullable String failed, int lead)
        {
            super(id, next, failed, null, 0f);
            this.index = index;
            this.waits = waits;
            this.lead = lead;
        }

        @Override
        protected void run(InteractionContext context, InteractionType type, Store<EntityStore> store, CommandBuffer<EntityStore> cb,
                           Ref<EntityStore> ref, AbilitySet set, CastState cast)
        {
            int packed = cast.keyMove(type, index);
            CompiledMove move = Casts.boundMove(set, packed);
            if (move == null)
            {
                fail(context);
                if (!waits) cancelChain(context);
                return;
            }
            int slot = CastState.slotOf(packed);
            if (waits && !serverConditionsHold(store, cb, ref, set, slot, move))
            {
                // Falls through to the next candidate on this key.
                fail(context);
                return;
            }
            CompiledMove tap = Casts.doubleTap(store, cb, ref, set, cast, slot, move, type);
            if (tap != null)
            {
                // The second press of a double tap: this chain was the plain move's, so it stops here.
                cancelChain(context);
                Casts.press(store, cb, ref, slot, tap.index, CastState.DRIVER_SERVER, -1);
                set.markDirty(AbilitySet.DIRTY_BIND);
                return;
            }
            Casts.Refusal r;
            if (Casts.settles(move))
            {
                // The Dodge key is also sprint: check now, fire once the press proves not to be a run.
                r = Casts.canCast(store, cb, ref, set, cast, slot, move.index);
                if (r == Casts.Refusal.NONE || r == Casts.Refusal.LANE_BUSY)
                {
                    Casts.defer(store, cb, ref, cast, slot, move.index);
                    return;
                }
            }
            else r = Casts.press(store, cb, ref, slot, move.index, CastState.DRIVER_SHELL, chainId(context), lead);
            if (r == Casts.Refusal.NONE) return;
            refused(cb, ref, set, slot, move, r, type);
            cancelChain(context);
            set.markDirty(AbilitySet.DIRTY_BIND);
        }

        private static boolean serverConditionsHold(Store<EntityStore> store, CommandBuffer<EntityStore> cb, Ref<EntityStore> ref,
                                                    AbilitySet set, int slot, CompiledMove move)
        {
            if (move.when == null) return true;
            A7World world = store.getResource(Ability7.worldType());
            EffectContext ctx = world.acquire().castFrame(store, cb, ref, set, slot, move, null, -1);
            try
            {
                for (int i = 0; i < move.whenExprs.length; i++)
                {
                    if (move.whenTiers[i] == 2 && !move.whenExprs[i].test(ctx))
                    {
                        Casts.trace("gate %s: '%s' is false, falling through", move.name, move.whenAtoms[i]);
                        return false;
                    }
                }
                return true;
            }
            finally
            {
                world.release(ctx);
            }
        }

        @Nonnull
        @Override
        public WaitForDataFrom getWaitForDataFrom() {
            return waits ? WaitForDataFrom.Server : WaitForDataFrom.None;
        }
    }

    // ======================== FOCUS ========================
    /**
     * The first step of a slot key under {@code FocusKeys}: the ability in that loadout slot becomes the
     * one the other keys run (see {@link KeyRouting}), then the key's own candidates run as usual. A
     * tap of the focused slot key puts it down when its tap window closes (InputBinder settles it), unless
     * it turned into a hold or the ability offers a {@code Taps: 2} move there (the second tap is that move's).
     */
    public static final class Focus extends Verb
    {
        public static final BuilderCodec<Focus> CODEC = BuilderCodec.builder(Focus.class, Focus::new, SimpleInstantInteraction.CODEC)
            .append(new KeyedCodec<>("Early", Codec.BOOLEAN), (i, v) -> i.early = v, i -> i.early).add()
            .build();

        /** Ticks past the commit before the lease is looked at: the gate after the commit parks the cast. */
        private static final int LEASE_GRACE_TICKS = 2;

        /**
         * The key's move presses at once (no commit hold, no server round trip), so a put-down need not wait out the tap
         * window: the cast it pressed being over already shows the press was a tap.
         */
        boolean early;

        public Focus() {}

        Focus(String id, @Nullable String next, boolean early)
        {
            super(id, next, null, null, 0f);
            this.early = early;
        }

        @Override
        protected void run(InteractionContext context, InteractionType type, Store<EntityStore> store, CommandBuffer<EntityStore> cb,
                           Ref<EntityStore> ref, AbilitySet set, CastState cast)
        {
            int k = KeyRouting.slotIndex(type);
            int slot = k >= 0 ? KeyRouting.instanceAt(set, k) : -1;
            if (slot < 0) return;
            // Reached past the native Use steps: say what the press was aimed at, so a door that lost to the focus shows why.
            if (type == InteractionType.Use) Casts.trace("use: fell through to focus (block %s, entity %s)", context.getTargetBlock(), context.getTargetEntity());
            long now = store.getExternalData().getWorld().getTick();
            int tps = Math.max(1, store.getExternalData().getWorld().getTps());
            boolean second = set.focus == k && set.focusTapKey == k && now - set.focusTapTick <= Math.round(Ability7.config().tapWindow() * tps);
            set.focusTapKey = k;
            set.focusTapTick = now;
            // Any slot key press settles a pending put-down: the press it was waiting on came.
            set.defocusSlot = -1;
            set.leaseSlot = -1;
            // Everything on the slot key: casting it leaves the mouse where it was.
            if (!KeyRouting.focusable(set.get(slot).resolved)) return;
            if (KeyRouting.lendsFocus(set.get(slot).resolved))
            {
                // Its other keys ride a slot key cast, so the focus is only lent to that cast, a tap included: InputBinder
                // hands it back once the ability has nothing running.
                if (set.focus(k)) Casts.trace("focus: slot %d (%s) lent to its cast", k + 1, set.get(slot).id);
                set.leaseSlot = k;
                set.leaseHeld = true;
                set.leaseAt = now + LEASE_GRACE_TICKS;
                return;
            }
            if (second)
            {
                // The second tap is the ability's double tap when it offers one, else the put-down.
                if (Casts.doubleTapOffered(store, cb, ref, set, slot, type)) return;
                set.focusTapKey = -1;
                set.focus(-1);
                Casts.trace("focus: slot %d put down", k + 1);
                return;
            }
            if (set.focus == k)
            {
                // A tap of the focused slot key puts it down, frees the mouse keys, once the tap window shows it was a tap:
                // InputBinder settles it, unless the ability still has a cast running (a held chant) by then.
                set.defocusSlot = k;
                set.defocusAt = now + Math.round(Ability7.config().tapWindow() * tps);
                set.defocusEarly = early ? now + LEASE_GRACE_TICKS : Long.MAX_VALUE;
                return;
            }
            if (!set.focus(k)) return;
            Casts.trace("focus: slot %d (%s)", k + 1, set.get(slot).id);
            // This press focused it. If it turns out to be a hold (a channel, a chant), the focus is only lent to it: InputBinder
            // looks once the hold would have committed and, if a slot key move is running then, puts the focus down after.
            set.leaseSlot = k;
            set.leaseHeld = false;
            set.leaseAt = now + Math.round(Ability7.config().slotHold() * tps) + LEASE_GRACE_TICKS;
        }
    }

    /**
     * The end of a slot key's commit hold (a charged move's, see {@link ShellCompiler#slotHoldTicks}): the press is a
     * hold, so the slot's own moves run next, and it keeps the focus a tap of the focused key would have put down.
     */
    public static final class Commit extends Verb
    {
        public static final BuilderCodec<Commit> CODEC = BuilderCodec.builder(Commit.class, Commit::new, SimpleInstantInteraction.CODEC).build();

        public Commit() {}

        Commit(String id, @Nullable String next) {
            super(id, next, null, null, 0f);
        }

        @Override
        protected void run(InteractionContext context, InteractionType type, Store<EntityStore> store, CommandBuffer<EntityStore> cb,
                           Ref<EntityStore> ref, AbilitySet set, CastState cast)
        {
            int k = KeyRouting.slotIndex(type);
            if (k >= 0 && set.focus == k && set.defocusSlot == k) set.defocusSlot = -1;
        }
    }

    /**
     * The config's {@code CycleKey} (Pick) when no ability offers a move on it: steps to the next loadout bar, or the
     * previous one while crouching. The binder gives the key back to an ability the moment one offers a move there.
     */
    public static final class CycleBar extends Verb
    {
        public static final BuilderCodec<CycleBar> CODEC = BuilderCodec.builder(CycleBar.class, CycleBar::new, SimpleInstantInteraction.CODEC).build();

        public CycleBar() {}

        CycleBar(String id) {
            super(id, null, null, null, 0f);
        }

        @Override
        protected void run(InteractionContext context, InteractionType type, Store<EntityStore> store, CommandBuffer<EntityStore> cb,
                           Ref<EntityStore> ref, AbilitySet set, CastState cast)
        {
            MovementStatesComponent mc = cb.getComponent(ref, MovementStatesComponent.getComponentType());
            MovementStates m = mc != null ? mc.getMovementStates() : null;
            boolean back = m != null && (m.crouching || m.forcedCrouching);
            if (set.setBar(set.bar() + (back ? -1 : 1))) Casts.trace("loadout: bar %d", set.bar() + 1);
        }
    }

    // ======================== RELEASE / CANCEL / STOP ========================
    /**
     * Letting go of a charge (or the end of an instant move's chain). The server counts the stages on
     * its own clock and decides fire or fizzle. Optimistic by default: the client plays the activation
     * and carries on; {@code Confirm} makes it wait for the verdict instead.
     */
    public static final class Release extends Verb
    {
        public static final BuilderCodec<Release> CODEC = BuilderCodec.builder(Release.class, Release::new, SimpleInstantInteraction.CODEC)
            .append(new KeyedCodec<>("Confirm", Codec.BOOLEAN), (i, v) -> i.confirm = v, i -> i.confirm).add()
            .append(new KeyedCodec<>("Stages", Codec.INTEGER), (i, v) -> i.stages = v, i -> i.stages).add()
            .append(new KeyedCodec<>("Step", Codec.INTEGER), (i, v) -> i.step = v, i -> i.step).add()
            .append(new KeyedCodec<>("Special", Codec.INTEGER), (i, v) -> i.special = v, i -> i.special).add()
            .build();

        boolean confirm;
        /** The stages the client saw when it let go, or -1 to leave it to the server's clock. */
        int stages = -1;
        /** The Chain step this release is (the client chose it), or -1. */
        int step = -1;
        /** The Specials slot this release plays (the binder offered it), or -1. */
        int special = -1;

        public Release() {}

        Release(String id, boolean confirm, @Nullable String next, @Nullable InteractionEffects effects, float runTime)
        {
            super(id, next, null, effects, runTime);
            this.confirm = confirm;
        }

        /**
         * A release that slows the walk to {@code moveSpeed} while its {@code runTime} runs (a swing's plant).
         * A Chain's swing or a special also claims the stages of its bracket and names its step or its slot; -1 for none.
         */
        static Release of(String id, boolean confirm, @Nullable String next, @Nullable InteractionEffects effects, float runTime, float moveSpeed,
                          int stages, int step, int special)
        {
            Release r = new Release(id, confirm, next, effects, runTime);
            r.stages = stages;
            r.step = step;
            r.special = special;
            r.horizontalSpeedMultiplier = moveSpeed;
            return r;
        }

        @Override
        protected void run(InteractionContext context, InteractionType type, Store<EntityStore> store, CommandBuffer<EntityStore> cb,
                           Ref<EntityStore> ref, AbilitySet set, CastState cast)
        {
            int lane = laneOf(context, cast);
            if (lane < 0) return;
            cast.lane(lane).lastChainTick = store.getExternalData().getWorld().getTick();
            if (!Casts.release(store, cb, ref, lane, stages, step, special) && confirm) fail(context);
        }

        @Nonnull
        @Override
        public WaitForDataFrom getWaitForDataFrom() {
            return confirm ? WaitForDataFrom.Server : WaitForDataFrom.None;
        }
    }

    /** The {@code Failed} branch of every charging or hold step: the client cancelled (other click, damage). */
    public static final class Cancel extends Verb
    {
        public static final BuilderCodec<Cancel> CODEC = BuilderCodec.builder(Cancel.class, Cancel::new, SimpleInstantInteraction.CODEC).build();

        public Cancel() {}

        Cancel(String id) {
            super(id, null, null, null, 0f);
        }

        @Override
        protected void run(InteractionContext context, InteractionType type, Store<EntityStore> store, CommandBuffer<EntityStore> cb,
                           Ref<EntityStore> ref, AbilitySet set, CastState cast)
        {
            int l = laneOf(context, cast);
            if (l < 0) return;
            CastState.Lane lane = cast.lane(l);
            CompiledMove move = Casts.activeMove(set, lane);
            if (move == null) return;
            if (lane.phase == CastState.CHARGE || (lane.phase == CastState.ACTIVE && move.until == CompiledMove.Until.RELEASE))
                Casts.end(store, cb, ref, l, EndReason.Cancelled);
        }
    }

    /**
     * Ends a held move when its key is let go ({@code Until: Release}, the hold step's release) or a
     * toggled one when its key is pressed again ({@code Until: Press}, bound while it runs: there the
     * lane is found by the key, since the toggle's own chain is long finished).
     */
    public static final class Stop extends Verb
    {
        public static final BuilderCodec<Stop> CODEC = BuilderCodec.builder(Stop.class, Stop::new, SimpleInstantInteraction.CODEC).build();

        public Stop() {}

        Stop(String id) {
            super(id, null, null, null, 0f);
        }

        @Override
        protected void run(InteractionContext context, InteractionType type, Store<EntityStore> store, CommandBuffer<EntityStore> cb,
                           Ref<EntityStore> ref, AbilitySet set, CastState cast)
        {
            int l = laneOf(context, cast);
            if (l < 0)
            {
                for (int i = 0; i < CastState.LANES && l < 0; i++)
                {
                    CompiledMove m = Casts.activeMove(set, cast.lane(i));
                    if (m != null && KeyRouting.claims(set, cast.lane(i).slot, m, type) && m.until == CompiledMove.Until.PRESS
                        && cast.lane(i).phase == CastState.ACTIVE) l = i;
                }
            }
            Casts.trace("stop (key %s)", type);
            if (l >= 0) Casts.stop(store, cb, ref, l);
        }
    }

    // ======================== REFUSED KEYS ========================
    /**
     * What a key runs while its move is cooling or unaffordable: refused at once, no charge, no animation.
     * Its candidate index names the refused move, which it reports as a {@link CastRefused}; -1 (the
     * fallthrough after every candidate failed) reports nothing.
     */
    public static final class Denied extends Verb
    {
        public static final BuilderCodec<Denied> CODEC = BuilderCodec.builder(Denied.class, Denied::new, SimpleInstantInteraction.CODEC)
            .append(new KeyedCodec<>("Index", Codec.INTEGER), (i, v) -> i.index = v, i -> i.index).add()
            .build();

        int index = -1;

        public Denied() {}

        Denied(String id, int index)
        {
            super(id, null, null, null, 0f);
            this.index = index;
        }

        @Override
        protected void run(InteractionContext context, InteractionType type, Store<EntityStore> store, CommandBuffer<EntityStore> cb,
                           Ref<EntityStore> ref, AbilitySet set, CastState cast)
        {
            int packed = cast.keyMove(type, index);
            CompiledMove move = Casts.boundMove(set, packed);
            if (move == null) return;
            int slot = CastState.slotOf(packed);
            refused(cb, ref, set, slot, move, Casts.canCast(store, cb, ref, set, cast, slot, move.index), type);
            putDownTap(store, cb, ref, set, type);
        }
    }

    /**
     * A tap of the focused slot key that can no longer become a cast (let go before its hold committed, or refused): put
     * the ability down now rather than when the tap window closes. Left to the window when the ability offers a double
     * tap on the key (the next tap may be that move's) or still has a cast running.
     */
    static void putDownTap(Store<EntityStore> store, CommandBuffer<EntityStore> cb, Ref<EntityStore> ref, AbilitySet set, InteractionType type)
    {
        int k = KeyRouting.slotIndex(type);
        if (k < 0 || set.defocusSlot != k || set.focus != k) return;
        int slot = KeyRouting.instanceAt(set, k);
        if (slot < 0 || Casts.doubleTapOffered(store, cb, ref, set, slot, type) || InputBinder.running(cb, ref, set, slot, false)) return;
        set.defocusSlot = -1;
        set.focus(-1);
        Casts.trace("focus: slot %d put down on release", k + 1);
    }

    /** Reports a refused key press ({@link CastRefused}); a busy lane and a press that went through report nothing. */
    static void refused(CommandBuffer<EntityStore> cb, Ref<EntityStore> ref, AbilitySet set, int slot, CompiledMove move,
                        Casts.Refusal refusal, InteractionType key)
    {
        if (refusal == Casts.Refusal.NONE || refusal == Casts.Refusal.LANE_BUSY || slot < 0 || slot >= set.count()) return;
        cb.invoke(ref, new CastRefused(set.get(slot).id, move.name, move.index, refusal, key));
    }

    /**
     * What a refused candidate runs when its ability also has a double tap on the key: no charge, no
     * animation, but the press is counted, so a double tap works while the plain move cools.
     */
    public static final class TapProbe extends Verb
    {
        public static final BuilderCodec<TapProbe> CODEC = BuilderCodec.builder(TapProbe.class, TapProbe::new, SimpleInstantInteraction.CODEC)
            .append(new KeyedCodec<>("Index", Codec.INTEGER), (i, v) -> i.index = v, i -> i.index).add()
            .build();

        int index;

        public TapProbe() {}

        TapProbe(String id, int index)
        {
            super(id, null, null, null, 0f);
            this.index = index;
        }

        @Override
        protected void run(InteractionContext context, InteractionType type, Store<EntityStore> store, CommandBuffer<EntityStore> cb,
                           Ref<EntityStore> ref, AbilitySet set, CastState cast)
        {
            int packed = cast.keyMove(type, index);
            CompiledMove move = Casts.boundMove(set, packed);
            if (move != null)
            {
                int slot = CastState.slotOf(packed);
                CompiledMove tap = Casts.doubleTap(store, cb, ref, set, cast, slot, move, type);
                if (tap != null)
                {
                    Casts.press(store, cb, ref, slot, tap.index, CastState.DRIVER_SERVER, -1);
                    set.markDirty(AbilitySet.DIRTY_BIND);
                    return;
                }
            }
            // The slot key's commit hold ends here when let go early: a tap, so a put-down need not wait out the window.
            putDownTap(store, cb, ref, set, type);
        }
    }

    // ======================== STEER (native MovementCondition) ========================
    /**
     * The engine's own movement check, run FIRST on a Dodge-key press (as the native dodge does), for
     * one reason: it is the only step whose client data carries the way the player's keys steer
     * ({@code movementDirection}), rather than how fast it happens to be moving. Every branch continues
     * to the gate; the server records the answer for the press about to be parked.
     */
    public static final class Steer extends MovementConditionInteraction
    {
        public static final BuilderCodec<Steer> CODEC = BuilderCodec.builder(Steer.class, Steer::new, MovementConditionInteraction.CODEC).build();

        public Steer() {}

        Steer(String id, String next)
        {
            this.id = id;
            this.failed = next;
            for (String field : new String[] { "forward", "back", "left", "right", "forwardLeft", "forwardRight", "backLeft", "backRight" })
            {
                try
                {
                    java.lang.reflect.Field f = MovementConditionInteraction.class.getDeclaredField(field);
                    f.setAccessible(true);
                    f.set(this, next);
                }
                catch (ReflectiveOperationException e)
                {
                    throw new IllegalStateException("MovementConditionInteraction." + field + " moved", e);
                }
            }
        }

        @Override
        protected void tick0(boolean firstRun, float time, @Nonnull InteractionType type, @Nonnull InteractionContext context, @Nonnull CooldownHandler cooldownHandler)
        {
            Ref<EntityStore> ref = context.getEntity();
            CommandBuffer<EntityStore> cb = context.getCommandBuffer();
            MovementDirection dir = context.getClientState() != null ? context.getClientState().movementDirection : null;
            if (ref != null && ref.isValid() && cb != null && dir != null)
            {
                CastState cast = cb.getComponent(ref, Ability7.castStateType());
                if (cast != null) Casts.steered(cast, dir, cb.getStore().getExternalData().getWorld().getTick());
            }
            super.tick0(firstRun, time, type, context, cooldownHandler);
        }
    }

    /** How a generated Charging step behaves beyond its timing: the move's interruption rules and the stage's mouse and camera. */
    public record Style(boolean displayProgress, boolean failOnDamage, boolean cancelOnOtherClick, @Nullable ChargingDelay delay,
                        float mouseTarget, float mouseDuration, @Nullable InteractionCameraSettings camera) {}

    // ======================== STAGE (native Charging) ========================
    /**
     * A native {@code Charging} step: the client holds its animation and slow while the key is down.
     * The server only keeps the lost-chain watchdog fed; stages themselves are timed by the server.
     */
    public static final class Stage extends ChargingInteraction
    {
        public static final BuilderCodec<Stage> CODEC = BuilderCodec.builder(Stage.class, Stage::new, ChargingInteraction.CODEC).build();

        public Stage() {}

        /** @param next seconds held → interaction id; already sorted keys are recomputed here */
        Stage(String id, Float2ObjectOpenHashMap<String> next, String failed, boolean indefinite, float speed, @Nullable InteractionEffects effects, Style style)
        {
            this.id = id;
            this.next = next;
            this.failed = failed;
            this.allowIndefiniteHold = indefinite;
            this.displayProgress = style.displayProgress();
            this.failOnDamage = style.failOnDamage();
            this.cancelOnOtherClick = style.cancelOnOtherClick();
            this.chargingDelay = style.delay();
            this.mouseSensitivityAdjustmentTarget = style.mouseTarget();
            this.mouseSensitivityAdjustmentDuration = style.mouseDuration();
            this.camera = style.camera();
            this.horizontalSpeedMultiplier = speed;
            if (effects != null) this.effects = effects;
            this.sortedKeys = next.keySet().toFloatArray();
            Arrays.sort(this.sortedKeys);
            float max = 0f;
            for (float k : this.sortedKeys) max = Math.max(max, k);
            this.highestChargeValue = max;
        }

        @Override
        protected void tick0(boolean firstRun, float time, @Nonnull InteractionType type, @Nonnull InteractionContext context, @Nonnull CooldownHandler cooldownHandler)
        {
            super.tick0(firstRun, time, type, context, cooldownHandler);
            touch(context);
        }

        @Override
        protected void simulateTick0(boolean firstRun, float time, @Nonnull InteractionType type, @Nonnull InteractionContext context, @Nonnull CooldownHandler cooldownHandler)
        {
            super.simulateTick0(firstRun, time, type, context, cooldownHandler);
            touch(context);
        }

        private static void touch(InteractionContext context)
        {
            Ref<EntityStore> ref = context.getEntity();
            CommandBuffer<EntityStore> cb = context.getCommandBuffer();
            InteractionChain chain = context.getChain();
            if (ref == null || cb == null || chain == null || !ref.isValid()) return;
            CastState cast = cb.getComponent(ref, Ability7.castStateType());
            if (cast != null) Casts.touch(cast, chain.getChainId(), cb.getStore().getExternalData().getWorld().getTick());
        }
    }

    // ======================== CHAIN (native Chaining) ========================
    /**
     * A native {@code Chaining} step, as a sword's swings are: the client picks the next entry itself (the
     * one after the last within {@code Within}, else the first) and plays it at once, so a string of
     * swings never waits on the server. The server follows the client's pick; each entry is a
     * {@link Release} that names its step.
     */
    public static final class Chain extends ChainingInteraction
    {
        public static final BuilderCodec<Chain> CODEC = BuilderCodec.builder(Chain.class, Chain::new, ChainingInteraction.CODEC).build();

        public Chain() {}

        Chain(String id, float within, String[] steps)
        {
            this.id = id;
            this.chainingAllowance = within;
            this.next = steps;
        }
    }

    // ======================== CONDITION (predicted tier) ========================
    /**
     * The engine's own {@code Condition}, so the client predicts it (crouching, running, jumping,
     * swimming, flying, gliding). Its fields are private, so it is built through its codec.
     */
    /**
     * The engine's own UseBlock: a press at a block with a Use interaction (a door, a chest, a bench) runs that and
     * ends; anything else fails on to {@code failed}. With {@link UseEntity} it goes in front of an ability on the Use
     * key, so a door or an NPC still wins the press.
     */
    public static final class UseBlock extends UseBlockInteraction
    {
        public static final BuilderCodec<UseBlock> CODEC = BuilderCodec.builder(UseBlock.class, UseBlock::new, UseBlockInteraction.CODEC).build();

        public UseBlock() {}

        static UseBlock of(String id, String failed)
        {
            UseBlock u = CODEC.decode(new BsonDocument(), EmptyExtraInfo.EMPTY);
            u.id = id;
            u.failed = failed;
            return u;
        }

        @Override
        protected void tick0(boolean firstRun, float time, @Nonnull InteractionType type, @Nonnull InteractionContext context,
                             @Nonnull CooldownHandler cooldownHandler)
        {
            super.tick0(firstRun, time, type, context, cooldownHandler);
            if (firstRun) Casts.trace("use: block %s -> %s", context.getTargetBlock(), context.getState().state);
        }
    }

    /** The plain first step of the native Use chain (see {@link ShellCompiler#nativeUseFirst}). */
    public static final class UseLead extends SimpleInteraction
    {
        public static final BuilderCodec<UseLead> CODEC = BuilderCodec.builder(UseLead.class, UseLead::new, SimpleInteraction.CODEC).build();

        public UseLead() {}

        static UseLead of(String id, String next)
        {
            UseLead u = CODEC.decode(new BsonDocument(), EmptyExtraInfo.EMPTY);
            u.id = id;
            u.next = next;
            return u;
        }
    }

    /** The engine's own UseEntity (talking to an NPC, mounting); no target fails on to {@code failed}. */
    public static final class UseEntity extends UseEntityInteraction
    {
        public static final BuilderCodec<UseEntity> CODEC = BuilderCodec.builder(UseEntity.class, UseEntity::new, UseEntityInteraction.CODEC).build();

        public UseEntity() {}

        static UseEntity of(String id, String failed)
        {
            UseEntity u = CODEC.decode(new BsonDocument(), EmptyExtraInfo.EMPTY);
            u.id = id;
            u.failed = failed;
            return u;
        }
    }

    /**
     * The engine's own BreakBlock with {@code Harvest}: picks up a block made to be gathered by hand (a pile of rocks,
     * sticks, a plant) and fails on to {@code failed} for anything else, so a wall still reaches the ability.
     */
    public static final class UseHarvest extends BreakBlockInteraction
    {
        public static final BuilderCodec<UseHarvest> CODEC = BuilderCodec.builder(UseHarvest.class, UseHarvest::new, BreakBlockInteraction.CODEC).build();

        public UseHarvest() {}

        static UseHarvest of(String id, String failed)
        {
            BsonDocument doc = new BsonDocument();
            doc.put("Harvest", new BsonBoolean(true));
            UseHarvest u = CODEC.decode(doc, EmptyExtraInfo.EMPTY);
            u.id = id;
            u.failed = failed;
            return u;
        }
    }

    public static final class Condition extends ConditionInteraction
    {
        public static final BuilderCodec<Condition> CODEC = BuilderCodec.builder(Condition.class, Condition::new, ConditionInteraction.CODEC).build();

        public Condition() {}

        /** @param key one of Crouching, Running, Jumping, Swimming, Flying, Gliding */
        static Condition of(String id, String key, boolean value, String next, String failed)
        {
            // Only the private flag goes through the codec; Next/Failed are asset references whose codec
            // wants an asset decode context, and they are plain protected fields anyway.
            BsonDocument doc = new BsonDocument();
            doc.put(key, new BsonBoolean(value));
            Condition c = CODEC.decode(doc, EmptyExtraInfo.EMPTY);
            c.id = id;
            c.next = next;
            c.failed = failed;
            return c;
        }
    }
}
