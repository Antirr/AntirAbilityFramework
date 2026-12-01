package me.antir.abilityframework.builtin.ability3.combat.block;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;

import javax.annotation.Nullable;

/**
 * Default {@link BlockingProvider}: the entity is blocking while its {@link AbilityData} flag
 * {@value #FLAG} is set. Guard/block abilities author this with the SetFlag action while their
 * channel is live (and clear it on end/interrupt), so any data-driven guard participates in
 * blocking without code.
 */
public final class AbilityDataFlagBlockingProvider implements BlockingProvider
{
    /** Flag spelling guard abilities set while channeling. */
    public static final String FLAG = "Blocking";

    private int flagKey = Integer.MIN_VALUE;

    @Nullable
    @Override
    public BlockState query(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> victim)
    {
        if (flagKey == Integer.MIN_VALUE) flagKey = DataKeys.intern(FLAG);
        return AbilityData.hasFlag(accessor, victim, flagKey) ? BlockState.DEFAULT : null;
    }
}
