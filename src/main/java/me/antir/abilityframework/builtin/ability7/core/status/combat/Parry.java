package me.antir.abilityframework.builtin.ability7.core.status.combat;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.core.status.Held;

import javax.annotation.Nonnull;

/**
 * A parry window: the next hit from the front is deflected instead of taken. Beats a {@link Guard}; a
 * window that does not claim the hit (lapsed, off-arc, refused) hands it to the guard, so both can sit
 * in one move.
 *
 * <pre>
 * { "Parry": 0.2 }
 * { "Parry": { "Seconds": "0.15 + 0.02 * Level", "Angle": 70, "Grace": 0.1,
 *              "OnParry": { "Stagger": [ { "Stun": { "Seconds": 0.8, "Disarm": false } } ],
 *                           "Riposte": [ { "Select": "Self" }, { "Status": { "Id": "Riposte", "Seconds": 0.45 } } ] } } }
 * </pre>
 *
 * <p>{@code Hit.Timing} in the hooks is the read quality: 1 on the opening tick, 0 at close and for a
 * chained deflect.
 */
public final class Parry extends Held
{
    float angle = 70f;
    /** Ticks the window stays open after a deflect, so one read answers the moment; 0 closes it. */
    long graceTicks;
    /** End the parrier's own cast. Off: a window inside a guard hold must not drop the hold. */
    boolean interruptSelf;
    /** End the attacker's Ability7 cast (the stagger; a native NPC swing needs a {@code Stun} in OnParry). */
    boolean interruptAttacker = true;
    /** The window's original length, the divisor of {@code Timing}. */
    long windowTicks;
    boolean chained;
    Reactions reactions = Reactions.NONE;

    public static Parry opened(long now, long windowTicks, float angle, long graceTicks, boolean interruptSelf,
                               boolean interruptAttacker, Reactions reactions)
    {
        Parry p = new Parry();
        p.windowTicks = Math.max(1L, windowTicks);
        p.until = now + p.windowTicks;
        p.angle = angle;
        p.graceTicks = Math.max(0L, graceTicks);
        p.interruptSelf = interruptSelf;
        p.interruptAttacker = interruptAttacker;
        p.reactions = reactions;
        return p;
    }

    /** Read quality in {@code [0, 1]}. */
    public float timing(long now)
    {
        if (chained || windowTicks <= 0L) return 0f;
        return Math.clamp((float) (until - now) / windowTicks, 0f, 1f);
    }

    /** Re-opens the window for the grace from now; false when there is none and the window should close. */
    boolean chain(long now)
    {
        if (graceTicks <= 0L) return false;
        until = now + graceTicks;
        chained = true;
        return true;
    }

    /** A window raised by the generic {@code Status} op has a deadline but no length yet. */
    @Override
    public void onAttached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands)
    {
        if (windowTicks > 0L) return;
        long now = store.getExternalData().getWorld().getTick();
        windowTicks = until == Long.MAX_VALUE ? 0L : Math.max(1L, until - now);
    }

    public float angle() {
        return angle;
    }

    public boolean interruptSelf() {
        return interruptSelf;
    }

    public boolean interruptAttacker() {
        return interruptAttacker;
    }

    public Reactions reactions() {
        return reactions;
    }

    @Override
    public Component<EntityStore> clone()
    {
        Parry p = new Parry();
        p.angle = angle;
        p.graceTicks = graceTicks;
        p.interruptSelf = interruptSelf;
        p.interruptAttacker = interruptAttacker;
        p.windowTicks = windowTicks;
        p.chained = chained;
        p.reactions = reactions;
        return copyHeld(p);
    }

    @Override
    public String toString() {
        return "Parry{" + windowTicks + "t, " + angle + "deg}";
    }
}
