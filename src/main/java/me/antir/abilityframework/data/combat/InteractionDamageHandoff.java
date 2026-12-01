package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * The handoff that lets an INTERACTION tag the hits it swings.
 *
 * <p>It exists because the engine leaves no seam where one is needed. {@code DamageEntityInteraction}
 * builds its {@link Damage} events and dispatches them inside a PRIVATE method, keyed by a PRIVATE
 * {@code MetaKey} — a subclass can see the interaction before and after, never the events in
 * between, and by the time it could reach them every reduction system has already read an untagged
 * hit. So the tag cannot be attached by the interaction; it has to be attached by a damage system,
 * and the only thing missing is for that system to know which interaction asked.
 *
 * <p>That is what this carries, and a thread local is the exact right size for it because
 * {@code commandBuffer.invoke(ref, damage)} dispatches SYNCHRONOUSLY, on the calling stack: every
 * damage system runs and returns before the interaction's tick does. The window opened around
 * {@code super.tick0} therefore covers precisely the hits that tick produced, on that world's
 * thread, and closes before anything else can look.
 *
 * <p>Nested windows are kept rather than flattened — a damage system that swings a second
 * interaction re-enters this — so {@link #begin} hands back what it displaced and {@link #end}
 * puts it back.
 */
public final class InteractionDamageHandoff
{
    private static final ThreadLocal<Pending> PENDING = new ThreadLocal<>();

    private InteractionDamageHandoff() {}

    /**
     * The interaction-authored set awaiting a hit, the attacker whose hits it belongs to, and the
     * move's own weight.
     *
     * <p>{@code scale} is the interaction's counterpart to a combat card's {@code @cardMult} and is
     * only consulted when the set names a channel: a channelled interaction is worth the wielder's
     * strength on that channel rather than what its own calculator worked out, and the scale is how
     * one move in a string says it is the heavy one.
     */
    public record Pending(Ref<EntityStore> attacker, DamageComposition types, float scale) {}

    /**
     * Opens the window. Returns whatever it displaced — hand that to {@link #end} in a
     * {@code finally}, so a system that throws mid-hit cannot leave a stale tag armed for the next
     * unrelated swing on this thread.
     */
    @Nullable
    public static Pending begin(@Nullable Ref<EntityStore> attacker, @Nullable DamageComposition types) {
        return begin(attacker, types, 1.0f);
    }

    /** As above, arming the move's weight alongside the set. */
    @Nullable
    public static Pending begin(@Nullable Ref<EntityStore> attacker, @Nullable DamageComposition types, float scale)
    {
        Pending previous = PENDING.get();
        // Armed on a CHANNEL alone as well as on causes. A move that says only how it is delivered is
        // opting into being worth the wielder's strength on that channel, which is the whole of what
        // it wanted to say, and the old emptiness test would have dropped it silently.
        boolean says = types != null && (!types.isEmpty() || types.channel() != DamageComposition.ABSENT);
        if (attacker == null || !says) PENDING.remove();
        else PENDING.set(new Pending(attacker, types, scale));
        return previous;
    }

    /** The move weight armed for {@code attacker}, or 1 when nothing is armed for them. */
    public static float scaleFor(@Nullable Ref<EntityStore> attacker)
    {
        Pending pending = PENDING.get();
        if (pending == null || attacker == null) return 1.0f;
        return same(pending.attacker(), attacker) ? pending.scale() : 1.0f;
    }

    /** Closes the window, restoring what {@link #begin} displaced. */
    public static void end(@Nullable Pending previous)
    {
        if (previous == null) PENDING.remove();
        else PENDING.set(previous);
    }

    /**
     * The set armed for {@code attacker}, or null.
     *
     * <p>The attacker is checked rather than trusted because the window is open across other
     * people's code: a reader system that answers a hit with a hit of its own (thorns, a riposte)
     * dispatches from inside it, and that damage is not the one the interaction swung.
     */
    @Nullable
    public static DamageComposition forAttacker(@Nullable Ref<EntityStore> attacker)
    {
        Pending pending = PENDING.get();
        if (pending == null || attacker == null) return null;
        return same(pending.attacker(), attacker) ? pending.types() : null;
    }

    /**
     * Ref identity by (store, index) rather than {@code equals}, which {@link Ref} does not override.
     * The interaction and the damage source read the same field today, so the objects are the same
     * one — this is what keeps that from being load-bearing.
     */
    private static boolean same(Ref<EntityStore> a, Ref<EntityStore> b)
    {
        return a == b || (a.getStore() == b.getStore() && a.getIndex() == b.getIndex());
    }
}
