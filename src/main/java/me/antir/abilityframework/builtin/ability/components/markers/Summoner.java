package me.antir.abilityframework.builtin.ability.components.markers;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;

import javax.annotation.Nullable;

/**
 * Worn by anybody with a summon standing; presence is the whole of it. Lets damage-path systems
 * ({@code SummonTamingSystems.DefendOwner}, {@code SummonSystems.Assist}) select owners by archetype
 * instead of reading every victim's records. Also exposes {@code Marker.Summoner} to content.
 *
 * <ul>
 * <li>Session-local: re-placed by {@code SummonSystems.Tend} after a relog, removed by
 *     {@code SummonTamingSystems.Sweep} when the last body goes.</li>
 * <li>For the tick between a summon being called and its spawn hook, a hit on the owner does not
 *     rally the pack.</li>
 * </ul>
 */
public final class Summoner implements IMarker
{
    public static ComponentType<EntityStore, Summoner> getComponentType() {
        return AbilityModule.get().getSummonerComponentType();
    }

    public static boolean isSummoner(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return false;
        return access.getComponent(ref, getComponentType()) != null;
    }

    @Override
    public Component<EntityStore> clone() {
        return new Summoner();
    }
}
