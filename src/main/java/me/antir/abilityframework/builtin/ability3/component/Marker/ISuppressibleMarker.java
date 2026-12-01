package me.antir.abilityframework.builtin.ability3.component.Marker;

import java.util.Set;

/**
 * A {@link IMarker} whose effect a suppressor can veto. The suppression <em>state</em> — a keyed
 * set of active source keys — lives on the marker itself (co-located), so a consumer that meets a
 * marked entity checks one predicate ({@link #isSuppressed}) without knowing which techniques are
 * suppressing it. Each suppressor owns one key ("OwnerImmune", "SimpleDomain", …); multiple compose,
 * and the mark is live again only once every key is lifted.
 *
 * <p>Put this on the marks that CAN be vetoed ({@code SureHitMarker}, and later {@code TargetMarker});
 * the suppressor components themselves ({@code OwnerImmune}, {@code DomainAmplification}) do NOT
 * implement it — they are the sources, written into a suppressible mark by
 * {@link MarkerSuppression}.
 */
public interface ISuppressibleMarker extends IMarker
{
    /** Active suppression source keys; empty = the mark is live. */
    Set<String> suppressedBy();

    /** Whether any source is currently vetoing this mark. */
    default boolean isSuppressed() {
        return !suppressedBy().isEmpty();
    }
}
