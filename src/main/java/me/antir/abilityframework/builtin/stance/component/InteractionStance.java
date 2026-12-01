package me.antir.abilityframework.builtin.stance.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.stance.StanceModule;
import me.antir.abilityframework.builtin.stance.data.StanceRegistry;
import me.antir.abilityframework.builtin.stance.data.Stance;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * WHICH STANCE an entity is in, and the little that entering one has to be able to undo.
 *
 * <p>The stance itself is content ({@code Ability/Stances/*.json}); this is the one line of state
 * that says which of them is in force. Everything else here exists because entering a stance
 * displaces something the entity owned and leaving has to hand it back.
 *
 * <h2>A name, not an id</h2>
 * {@link #stance} is the asset id as a string, not the store's index. The framework's dense indices
 * are interned in first-seen order and are explicitly not persistable; a stance outlives a restart
 * by definition, because it is a posture somebody chose rather than a session artefact, so the
 * spelling is what goes to disk.
 *
 * <h2>Why "off" is a stance too</h2>
 * A project is expected to keep one stance installed at all times, including the resting one, so
 * that the resting keys (a toggle, a traversal move) are content like everything else rather than an
 * {@code if (!enabled)} branch in Java. Clearing the name to {@code ""} still works and means "own
 * no input", which is what a project with nothing to say when resting should write.
 *
 * @see Stance
 * @see me.antir.abilityframework.builtin.stance.systems.StanceSystems
 */
public class InteractionStance implements Component<EntityStore>
{
    // ======================== PERSISTED ========================
    /** The stance asset id in force, or {@code ""} for none. */
    @Nonnull
    private String stance = "";

    /**
     * The loadout bar that was focused when this stance parked us on its own bar, restored on the way
     * out; {@code ""} when nothing was displaced.
     *
     * <p>A NAME rather than an index, because gen-4 bar indices are positions in a list that
     * {@code addLayout} appends to as assets load: an index recorded before a layout file landed
     * points at a different bar afterwards.
     */
    @Nonnull
    private String previousBar = "";

    // ======================== TRANSIENT ========================
    /**
     * A stance laid OVER {@link #stance} for the duration of something that is holding a key open —
     * a channel that re-points a button while it runs, and nothing longer-lived than that.
     *
     * <p>It contributes its override table and NOTHING else. Bars, carriers, {@link #previousBar}
     * and the leave/enter dance all stay the base stance's business, which is what makes an overlay
     * safe to push from inside a cast: a technique that wants Secondary for a wheel does not also
     * want to move the player off the bar they are casting from, and would have no way to put them
     * back if it did.
     *
     * <p>Transient, and that is the contract rather than an optimisation. An overlay belongs to
     * something that is currently running; a relog ends everything that was running, so an overlay
     * that survived one would re-point a key with nothing left to answer it and no teardown to come.
     * The pusher is expected to drop it in a {@code Finally}, and the transience is the backstop for
     * every path that never gets there.
     */
    @Nonnull
    public transient String overlay = "";

    /**
     * The stance the reconcile has actually rendered. Differs from {@link #stance} for exactly one
     * tick after a switch, which is how the reconcile knows to run the LEAVING half of the old
     * stance before the entering half of the new one.
     *
     * <p>Transient on purpose: after a relog the rendered state is nothing, so the first tick back
     * re-enters. That is also what re-parks a bar and re-installs the overrides for a player who
     * logged out in a stance, with no join hook to remember.
     */
    @Nonnull
    public transient String applied = "";

    /**
     * Hash of everything the override table depends on: the stance and the hand. Equal means there
     * is nothing to compute, which is the case on all but a handful of ticks in a session.
     */
    public transient int stamp;

    /** Ticks since the last full reconcile, driving the re-assert heartbeat. */
    public transient int ticksSinceAssert;

    /** Whether {@code StanceSystems.Visual} is currently spoofing this entity's equipment. */
    public transient boolean spoofing;

    /** Hash of everything the client can see about this entity's equipment, plus the chosen carrier. */
    public transient int visualFingerprint;

    /** Ticks since the last equipment push, driving the visual re-assert heartbeat. */
    public transient int visualTicksSincePush;

    @Nonnull
    public static final BuilderCodec<InteractionStance> CODEC = BuilderCodec.builder(InteractionStance.class, InteractionStance::new)
            .append(new KeyedCodec<>("Stance", Codec.STRING), (s, v) -> s.stance = v != null ? v : "", s -> s.stance).add()
            .append(new KeyedCodec<>("PreviousBarName", Codec.STRING), (s, v) -> s.previousBar = v != null ? v : "", s -> s.previousBar).add()
            .build();

    @Nullable
    public static ComponentType<EntityStore, InteractionStance> getComponentType() {
        return StanceModule.componentType();
    }

    @Nullable
    public static InteractionStance of(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref)
    {
        ComponentType<EntityStore, InteractionStance> type = getComponentType();
        return type != null ? accessor.getComponent(ref, type) : null;
    }

    /** The stance id in force, or {@code ""}. */
    @Nonnull
    public String stance() {
        return this.stance;
    }

    /** The compiled stance in force, or null when none is set or the name names nothing. */
    @Nullable
    public Stance resolved() {
        return StanceRegistry.of(this.stance);
    }

    /** The overlay id in force, or {@code ""}. */
    @Nonnull
    public String overlay() {
        return this.overlay;
    }

    /** The compiled overlay in force, or null when none is pushed or the name names nothing. */
    @Nullable
    public Stance resolvedOverlay() {
        return StanceRegistry.of(this.overlay);
    }

    /**
     * Lays a stance over this one for the length of whatever is holding a key open, or clears it
     * with {@code null}. Renders nothing itself, on the same rule {@link #setStance} follows.
     *
     * @return whether the overlay actually changed
     */
    public boolean setOverlay(@Nullable String id)
    {
        String next = id != null ? id : "";
        if (next.equals(this.overlay)) return false;
        this.overlay = next;
        return true;
    }

    /**
     * Puts this entity in a stance. Renders nothing itself: the reconcile notices on its next tick,
     * which is what keeps entering and leaving on one code path whether the change came from an
     * interaction, a command, a join hook or a relog.
     *
     * @return whether the stance actually changed
     */
    public boolean setStance(@Nullable String id)
    {
        String next = id != null ? id : "";
        if (next.equals(this.stance)) return false;
        this.stance = next;
        return true;
    }

    public boolean isIn(@Nullable String id) {
        return id != null && id.equals(this.stance);
    }

    @Nonnull
    public String previousBar() {
        return this.previousBar;
    }

    public void setPreviousBar(@Nullable String name) {
        this.previousBar = name != null ? name : "";
    }

    /** Forces the next tick to recompute, whatever the stamp says. For an out-of-band change. */
    public void invalidate()
    {
        this.stamp = 0;
        this.ticksSinceAssert = Integer.MAX_VALUE;
        this.visualFingerprint = 0;
    }

    @Nonnull
    @Override
    public Component<EntityStore> clone()
    {
        InteractionStance copy = new InteractionStance();
        copy.stance = this.stance;
        copy.previousBar = this.previousBar;
        copy.overlay = this.overlay;
        copy.applied = this.applied;
        copy.stamp = this.stamp;
        copy.ticksSinceAssert = this.ticksSinceAssert;
        copy.spoofing = this.spoofing;
        copy.visualFingerprint = this.visualFingerprint;
        copy.visualTicksSincePush = this.visualTicksSincePush;
        return copy;
    }
}
