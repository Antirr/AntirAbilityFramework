package me.antir.abilityframework.builtin.ability.data.marker;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Which lifecycle systems a marker wants; {@code AbilityModule.registerMarker} turns the set into
 * system registrations. A class declares it with {@link Lifetime}; the presets are the fallback.
 */
public enum MarkerLifetime
{
    /**
     * onAttached/onDetached hooks run. Installs two systems: {@code MarkerSystems.Reactor} (add/remove
     * on a live entity) and {@code MarkerSystems.Boundary} (arriving/leaving with the carrier).
     */
    REACT,
    /** {@code MarkerSystems.Tick}: calls onTick every tick. In neither preset. */
    TICK,
    /**
     * Treat replacing the mark as detach-then-attach. The engine routes {@code putComponent} over an
     * existing mark to {@code onComponentSet}, which the reactor otherwise ignores. Needed when
     * {@code onAttached} installs something outside the mark (e.g. a stun re-applied longer). Only
     * safe for marks idempotent about the pair. In neither preset.
     */
    REINSTALL,
    /** {@code MarkerSystems.Expiry}: drops the mark once its expiryTick passes. */
    EXPIRE,
    /** {@code MarkerSystems.Clear}: drops the mark when its carrier dies. */
    CLEAR_ON_DEATH,
    /**
     * {@code MarkerSystems.Boundary} drops the mark when its carrier loads from disk. Only meaningful
     * for a codec-registered mark that must be saved but not come back armed.
     */
    PURGE_ON_LOAD;

    /** Session-local marks: the framework owns the whole lifetime. */
    public static final Set<MarkerLifetime> SESSION = Set.of(REACT, EXPIRE, CLEAR_ON_DEATH);
    /** Persistent marks: whatever saved them owns clearing them, so reaction hooks only. */
    public static final Set<MarkerLifetime> PERSISTENT = Set.of(REACT);

    /**
     * The set a marker class declares with {@link Lifetime} (inherited), or null when it has none.
     * Null ("use the default") and empty ("governed by nothing") must be kept apart.
     */
    @Nullable
    public static Set<MarkerLifetime> getLifetime(@Nonnull Class<?> markerClass)
    {
        Lifetime declared = markerClass.getAnnotation(Lifetime.class);
        if (declared == null) return null;

        EnumSet<MarkerLifetime> lifetime = EnumSet.noneOf(MarkerLifetime.class);
        Collections.addAll(lifetime, declared.value());
        return lifetime;
    }
}
