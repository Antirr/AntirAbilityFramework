package me.antir.abilityframework.builtin.ability.components.markers;

import me.antir.abilityframework.builtin.ability.data.marker.Marks;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Which marks on this entity are vetoed ("does it count right now"), and by which sources.
 *
 * <ul>
 * <li>Separate from the marks so a veto (e.g. a ward) outlives the mark's own removal and re-adding.</li>
 * <li>Keyed by source, not counted: re-adding is a no-op and a source can only lift its own veto.</li>
 * <li>Session-local (no codec).</li>
 * <li>Marks are named by the spelling {@code AddComponent} takes.</li>
 * </ul>
 */
public final class MarkerSuppression implements Component<EntityStore>
{
    /** Marker name to the set of sources currently vetoing it. Never holds an empty set. */
    private final Map<String, Set<String>> byMarker = new LinkedHashMap<>();

    public static ComponentType<EntityStore, MarkerSuppression> getComponentType() {
        return AbilityModule.get().getMarkerSuppressionType();
    }

    // ======================== READING ========================
    /** False when the component is absent (the usual case). */
    public static boolean isSuppressed(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                       String marker)
    {
        if (ref == null || !ref.isValid()) return false;

        MarkerSuppression suppression = access.getComponent(ref, getComponentType());
        return suppression != null && suppression.suppressed(marker);
    }

    public boolean suppressed(String marker) {
        return this.byMarker.containsKey(marker);
    }

    /** For diagnostics; empty when none. */
    public Set<String> sources(String marker) {
        return this.byMarker.getOrDefault(marker, Set.of());
    }

    /** {@link #sources} tolerating an absent component; for diagnosing leaked vetoes. */
    public static Set<String> sourcesOn(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                        String marker)
    {
        if (ref == null || !ref.isValid()) return Set.of();

        MarkerSuppression suppression = access.getComponent(ref, getComponentType());
        return suppression == null ? Set.of() : suppression.sources(marker);
    }

    public boolean isEmpty() {
        return this.byMarker.isEmpty();
    }

    // ======================== WRITING ========================
    /** @return whether this veto started the suppression */
    public boolean suppress(String marker, String source)
    {
        Set<String> sources = this.byMarker.get(marker);
        boolean started = sources == null;
        if (started) this.byMarker.put(marker, sources = new LinkedHashSet<>());
        sources.add(source);
        return started;
    }

    /**
     * Drops one source's veto; the entry goes with its last source, so {@link #isEmpty} is exact.
     *
     * @return whether that was the last source, so the mark counts again
     */
    public boolean release(String marker, String source)
    {
        Set<String> sources = this.byMarker.get(marker);
        if (sources == null || !sources.remove(source)) return false;
        if (!sources.isEmpty()) return false;

        this.byMarker.remove(marker);
        return true;
    }

    @Override
    public Component<EntityStore> clone()
    {
        MarkerSuppression copy = new MarkerSuppression();
        for (Map.Entry<String, Set<String>> entry : this.byMarker.entrySet())
            copy.byMarker.put(entry.getKey(), new LinkedHashSet<>(entry.getValue()));
        return copy;
    }
}
