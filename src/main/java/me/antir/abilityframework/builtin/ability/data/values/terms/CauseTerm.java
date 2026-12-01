package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import me.antir.abilityframework.data.combat.DamageCauses;

import javax.annotation.Nullable;

/**
 * {@code Cause.<Id>}: 1 when the hit a reaction is answering is of that damage cause or any cause
 * inheriting from it (the same chain walk the engine's elemental reactions use).
 *
 * <pre>
 * { "Require": "Cause.CursedTrait" }     // Icy, Rough, Electric: the whole family
 * { "Require": "!Cause.Fall" }
 * </pre>
 *
 * <ul>
 * <li>The index resolves on first read, not at link: a reaction may compile before
 *     {@code DamageCause}'s store loads. It is cached only once it resolves.</li>
 * <li>0 outside a reaction, so a misplaced guard refuses rather than passes.</li>
 * </ul>
 */
public final class CauseTerm implements Term
{
    public static final Binder BINDER = args ->
        args == null || args.isEmpty() ? null : new CauseTerm(args);

    private final String causeId;

    /** Not volatile: racing resolvers write the same int from an immutable map. */
    private int index = DamageCauses.UNKNOWN;
    private boolean resolved;

    private CauseTerm(String causeId) {
        this.causeId = causeId;
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        MarkerSignal.Signal signal = context.signal();
        if (signal == null) return 0.0f;

        int wanted = index();
        if (wanted < 0) return 0.0f;

        return DamageCauses.isA((int) signal.get(MarkerSignal.CAUSE), wanted) ? 1.0f : 0.0f;
    }

    private int index()
    {
        if (this.resolved) return this.index;

        this.index = DamageCauses.indexOf(this.causeId);
        // Latched only once it answered, so an early lookup cannot cache "unknown" forever.
        this.resolved = this.index >= 0;
        return this.index;
    }
}
