package me.antir.abilityframework.builtin.ability.data.query;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;

/**
 * Something a {@code Query} can sweep: a shape in the world, or a set the caster already carries.
 * Registered by name through {@code AbilityVocabulary.registerQuerySource}.
 *
 * <p>A source only produces and offers candidates; filtering, capping, sorting and storage belong to
 * the {@link QueryCollector}.
 */
public interface IQuerySource
{
    /** Bitmask of {@link QueryKind#bit}; read at compile so asking for an unsupported kind is a load error. */
    int kinds();

    /**
     * Whether this may run during a probe (gate "could this be cast", asked every frame per HUD slot).
     * Only sources reading caster-held state (e.g. {@code Self}) should say true; world sweeps must not.
     * During a probe a non-probeable source finds nothing, so options built on it never claim at the
     * gate (hence {@code StopWhenIdle} is opt-in).
     */
    default boolean probeable() {
        return false;
    }

    /**
     * True when the source already stops at terrain (rays, engine selectors), skipping the collector's
     * coarser line-of-sight walk. Not "ignores terrain": a through-walls source leaves this false and
     * the author writes {@code "LineOfSight": false}.
     */
    default boolean resolvesOcclusion() {
        return false;
    }

    /**
     * Sweeps, offering everything found. Check {@link QueryCollector#wants} and
     * {@link QueryCollector#full} to keep capped sweeps cheap; call {@link QueryCollector#origin} first,
     * since sight and distance ordering measure from it.
     */
    void collect(QueryCollector out);

    /**
     * Draws the volume about to be tested when sweep debugging is on; only the source knows its shape.
     * Called immediately before {@code collect} with the same context. No-op by default ({@code Selector}
     * is drawn by the engine; {@code Inside} has no shape of its own).
     */
    default void outline(AbilityContext ctx, QueryDebug draw) {}
}
