package me.antir.abilityframework.builtin.ability3.core.cast;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * Something a victim-side install can be anchored to, so it unwinds when its parent does
 * (moves-runners-dispatch design 7). Implemented by both live shapes — a {@code Cast} and a
 * {@code Runner} — because a foreign channel is spawned from whichever of the two happened to
 * be running, and the grab programs genuinely use both.
 *
 * <p>Deliberately two methods: the point is NOT to re-merge the types the cast-lifecycle
 * refactor just split, only to name the one thing they share.
 */
public interface DependencyAnchor
{
    boolean isEnding();

    /** Registers a dependent runner on another entity (the victim's Held channel). */
    void addDependent(Ref<EntityStore> entity, int runnerId);
}
