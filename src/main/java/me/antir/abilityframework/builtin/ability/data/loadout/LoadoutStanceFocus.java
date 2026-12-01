package me.antir.abilityframework.builtin.ability.data.loadout;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.stance.StanceFocus;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Bridges the loadout-agnostic stance module to ability bars; installed at {@code AbilityModule}
 * setup. A no-op for entities without a loadout component.
 */
public final class LoadoutStanceFocus implements StanceFocus
{
    @Nullable
    @Override
    public String activeBar(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref)
    {
        AbilityLoadoutComponent loadout = loadout(accessor, ref);
        return loadout != null ? loadout.activeBarName() : null;
    }

    /**
     * Installs a stale layout first, then answers the first candidate bar held. A stance can be entered
     * before its bars are granted; the caller keeps asking.
     */
    @Nullable
    @Override
    public String firstHeld(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref,
                            @Nonnull String[] candidates)
    {
        AbilityLoadoutComponent loadout = loadout(accessor, ref);
        if (loadout == null) return null;

        loadout.installIfStale();
        for (String candidate : candidates)
        {
            if (loadout.bar(candidate) != null) return candidate;
        }
        return null;
    }

    @Override
    public void focus(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref,
                      @Nonnull String bar, boolean deselect)
    {
        AbilityLoadoutComponent loadout = loadout(accessor, ref);
        if (loadout == null) return;

        loadout.setActiveBar(bar);
        if (deselect) loadout.deselect(bar);
    }

    @Nullable
    private static AbilityLoadoutComponent loadout(@Nonnull ComponentAccessor<EntityStore> accessor,
                                                   @Nonnull Ref<EntityStore> ref)
    {
        return accessor.getComponent(ref, AbilityLoadoutComponent.getComponentType());
    }
}
