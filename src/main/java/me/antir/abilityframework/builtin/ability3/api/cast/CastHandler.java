package me.antir.abilityframework.builtin.ability3.api.cast;

import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * THE extension point for host mods on the cast path (cast-lifecycle-refactor step 9): one base
 * type, "when" declared as data, the backend owning ordering and execution.
 *
 * <p>Deliberately the {@code ISystem} shape rather than a bag of registries — a handler says what
 * it is and the framework decides when to run it, so adding a phase does not mean adding a
 * registration method, and a handler's declaration is readable without knowing which list it was
 * put in.
 *
 * <p>The framework never learns what a vow, a domain or a sentence IS. It knows there is work to
 * run at PRECHECK and work to run at ACTIVATE, and that the first veto wins.
 *
 * <p><b>Why not ECS system groups.</b> A cast verdict is produced synchronously inside whoever
 * pressed the button, and the player doors act on the returned {@code CastResult} immediately.
 * Routing them through {@code commandBuffer.invoke} to get real groups would cost a sync point on
 * every press. Groups stay where work is genuinely scheduled: the tick systems.
 */
public abstract class CastHandler
{
    /** WHEN this runs. Data, not which registry you picked. */
    public CastPhase getPhase() {
        return CastPhase.ACTIVATE;
    }

    /** Ordering within the phase; ties break on registration order. */
    public int getOrder() {
        return 0;
    }

    /**
     * Optional archetype filter; null = every caster. Tested against the caster before the handler
     * is called, so a handler that only cares about entities with its own component costs one
     * archetype test rather than a component fetch per press.
     */
    @Nullable
    public Query<EntityStore> getQuery() {
        return null;
    }

    public abstract void handle(CastAttempt attempt);
}
