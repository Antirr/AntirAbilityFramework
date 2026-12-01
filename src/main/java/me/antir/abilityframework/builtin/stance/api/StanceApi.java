package me.antir.abilityframework.builtin.stance.api;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.stance.component.InteractionStance;
import me.antir.abilityframework.builtin.stance.data.StanceRegistry;
import me.antir.abilityframework.builtin.stance.data.Stance;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * The door onto {@link InteractionStance} for anything outside this module: an interaction, a
 * command, a join hook, a menu button.
 *
 * <p>Every writer here does the same small thing, which is to change a string on a component. None
 * of them installs an override, moves a bar or touches equipment, because
 * {@code StanceSystems.Reconcile} does all of that off the component's own state on its next tick.
 * That is what keeps entering, leaving, switching, relogging and hot-reloading on one code path
 * instead of five, and it is why there is no "exit sequence" for a caller to remember.
 */
public final class StanceApi
{
    private StanceApi() {}

    /** No stance, spelled the way the component spells it. */
    public static final String NONE = "";

    // ======================== READS ========================
    /** The stance id this entity is in, or {@link #NONE}. */
    @Nonnull
    public static String current(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref)
    {
        InteractionStance state = InteractionStance.of(accessor, ref);
        return state != null ? state.stance() : NONE;
    }

    /** The compiled stance this entity is in, or null. */
    @Nullable
    public static Stance stanceOf(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref)
    {
        InteractionStance state = InteractionStance.of(accessor, ref);
        return state != null ? state.resolved() : null;
    }

    /** Whether this entity is in a named stance. A null or empty id always answers false. */
    public static boolean isIn(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref,
                               @Nullable String id)
    {
        if (id == null || id.isEmpty()) return false;
        InteractionStance state = InteractionStance.of(accessor, ref);
        return state != null && state.isIn(id);
    }

    /** Whether a stance by this name exists at all. For a caller that wants to refuse out loud. */
    public static boolean exists(@Nullable String id) {
        return StanceRegistry.of(id) != null;
    }

    // ======================== WRITES ========================
    /**
     * Puts an entity in a stance, attaching the component if it has none.
     *
     * <p>Through {@code PendingAttach} rather than a raw add, because a command buffer cannot see its
     * own pending adds: a second writer in the same tick would queue a second attach behind ours and
     * throw on flush.
     *
     * <p>An id naming no stance is refused rather than accepted as "off", because those are different
     * mistakes. A typo should leave the entity where it was and be visible to the caller; clearing a
     * stance is {@link #clear} and is spelled as such.
     *
     * @return whether the stance changed
     */
    public static boolean set(@Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Ref<EntityStore> ref,
                              long tick, @Nullable String id)
    {
        if (id == null || id.isEmpty()) return clear(commandBuffer, ref);
        if (StanceRegistry.of(id) == null) return false;

        ComponentType<EntityStore, InteractionStance> type = InteractionStance.getComponentType();
        if (type == null) return false;

        InteractionStance state = me.antir.abilityframework.components.PendingAttach.attach(
            commandBuffer, ref, type, InteractionStance::new, tick);
        return state != null && state.setStance(id);
    }

    /**
     * Puts an entity in a stance only if it is in NONE, attaching the component if it has none.
     *
     * <p>The join-hook form, off a {@code Store} rather than a buffer, because a join runs outside
     * any command buffer and {@code ensureAndGetComponent} is the right door there. Idempotent by
     * construction: an entity that has already chosen a stance keeps it, so a hook may call this on
     * every join without ever overriding what somebody picked.
     *
     * @return whether a stance was set
     */
    public static boolean ensure(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                                 @Nullable String id)
    {
        if (id == null || id.isEmpty() || StanceRegistry.of(id) == null) return false;

        ComponentType<EntityStore, InteractionStance> type = InteractionStance.getComponentType();
        if (type == null) return false;

        InteractionStance state = store.ensureAndGetComponent(ref, type);
        if (state == null || !state.stance().isEmpty()) return false;

        return state.setStance(id);
    }

    /**
     * Takes an entity out of every stance without removing the component.
     *
     * <p>Distinct from removing it: the component is cheap, and keeping it is what lets a project
     * install a RESTING stance later without a join hook noticing the entity has none. Removing it is
     * for an entity that should never have had one.
     */
    public static boolean clear(@Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Ref<EntityStore> ref)
    {
        ComponentType<EntityStore, InteractionStance> type = InteractionStance.getComponentType();
        if (type == null) return false;

        InteractionStance state = commandBuffer.getComponent(ref, type);
        return state != null && state.setStance(NONE);
    }

    /**
     * Takes an entity out of every stance off a {@code Store}, for a caller outside a command buffer.
     *
     * <p>The counterpart to {@link #ensure}, and it exists for the same reason: a join hook, a config
     * apply and an admin command all run on the world thread with no buffer in hand, and reaching for
     * {@code InteractionStance} directly is how a project ends up knowing the component's spelling for
     * "no stance".
     *
     * <p>Attaches nothing. An entity with no component is already in no stance, so there is nothing to
     * write, and attaching one to say so would hand {@code Reconcile} an entity to tick forever for no
     * reason.
     *
     * @return whether the stance changed
     */
    public static boolean clear(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref)
    {
        InteractionStance state = InteractionStance.of(store, ref);
        return state != null && state.setStance(NONE);
    }

    /**
     * Moves to the stance the current one names as its {@code Next}.
     *
     * <p>The order belongs to the stances rather than to the key that walks them, so one root
     * interaction serves every stance and the ring is changed by editing an asset. An entity in no
     * stance, or in one that ends the chain, takes {@code fallback} instead, which is how the same
     * key is both the way round and the way IN.
     *
     * @return the stance now in force, or {@link #NONE}
     */
    @Nonnull
    public static String cycle(@Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Ref<EntityStore> ref,
                               long tick, @Nullable String fallback)
    {
        Stance stance = stanceOf(commandBuffer, ref);
        String next = stance != null ? stance.next() : null;
        if (next == null || next.isEmpty()) next = fallback;

        if (next != null && !next.isEmpty()) set(commandBuffer, ref, tick, next);
        return current(commandBuffer, ref);
    }

    /**
     * {@link #cycle(CommandBuffer, Ref, long, String)} off a {@code Store}, for a caller outside a
     * command buffer: a command runs on the world thread with none in hand.
     *
     * @return the stance now in force, or {@link #NONE}
     */
    @Nonnull
    public static String cycle(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               @Nullable String fallback)
    {
        ComponentType<EntityStore, InteractionStance> type = InteractionStance.getComponentType();
        if (type == null) return NONE;

        InteractionStance state = store.ensureAndGetComponent(ref, type);
        if (state == null) return NONE;

        Stance stance = state.resolved();
        String next = stance != null ? stance.next() : null;
        if (next == null || next.isEmpty()) next = fallback;

        if (next != null && StanceRegistry.of(next) != null) state.setStance(next);
        return state.stance();
    }

    /**
     * Flips between a stance and another one, which is the two-key case a cycle cannot express
     * cheaply: press to enter, press again to go back to where entering came from.
     *
     * @return the stance now in force
     */
    @Nonnull
    public static String toggle(@Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Ref<EntityStore> ref,
                                long tick, @Nonnull String id, @Nullable String off)
    {
        if (isIn(commandBuffer, ref, id))
        {
            if (off == null || off.isEmpty()) clear(commandBuffer, ref);
            else set(commandBuffer, ref, tick, off);
        }
        else set(commandBuffer, ref, tick, id);

        return current(commandBuffer, ref);
    }

    // ======================== OVERLAYS ========================
    /**
     * Lays a stance's KEYS over whatever stance the entity is in, for as long as something is holding
     * them open — a channel that wants one button to mean something else while it runs.
     *
     * <p>Not a stance change. The entity stays in the stance it chose, keeps its bar, keeps its
     * carrier, and the overlay contributes its override table and nothing else. That division is what
     * makes this safe to call from inside a cast: entering a real stance mid-channel would move the
     * loadout out from under the ability doing the casting, and leaving would have to put it back.
     *
     * <p>ONE overlay at a time, deliberately. Two things holding the same key open have no winner,
     * and a stack would only postpone the question to whichever of them let go first — so a second
     * push replaces the first.
     *
     * @return whether the overlay changed
     */
    public static boolean setOverlay(@Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Ref<EntityStore> ref,
                                     long tick, @Nullable String id)
    {
        if (id == null || id.isEmpty()) return clearOverlay(commandBuffer, ref);
        if (StanceRegistry.of(id) == null) return false;

        ComponentType<EntityStore, InteractionStance> type = InteractionStance.getComponentType();
        if (type == null) return false;

        InteractionStance state = me.antir.abilityframework.components.PendingAttach.attach(
            commandBuffer, ref, type, InteractionStance::new, tick);
        return state != null && state.setOverlay(id);
    }

    /** Drops the overlay. Safe on an entity that has none, which is what a teardown needs. */
    public static boolean clearOverlay(@Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Ref<EntityStore> ref)
    {
        ComponentType<EntityStore, InteractionStance> type = InteractionStance.getComponentType();
        if (type == null) return false;

        InteractionStance state = commandBuffer.getComponent(ref, type);
        return state != null && state.setOverlay(NONE);
    }

    /** The same off a {@code Store}, for a teardown that runs outside a command buffer. */
    public static boolean clearOverlay(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref)
    {
        InteractionStance state = InteractionStance.of(store, ref);
        return state != null && state.setOverlay(NONE);
    }

    /** The overlay in force, or {@link #NONE}. */
    @Nonnull
    public static String overlay(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref)
    {
        InteractionStance state = InteractionStance.of(accessor, ref);
        return state != null ? state.overlay() : NONE;
    }
}
