package me.antir.abilityframework.builtin.ability.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.SensorBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.npc.NpcAbilities;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Matches while an ability's armed stance is the named one. @see BuilderSensorAbilityState */
public class SensorAbilityState extends SensorBase
{
    protected final String ability;
    protected final String state;

    public SensorAbilityState(@Nonnull BuilderSensorAbilityState builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.ability = builder.getAbility(support);
        this.state = builder.getState(support);
    }

    @Override
    public boolean matches(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           double dt, @Nonnull Store<EntityStore> store)
    {
        if (!super.matches(ref, executionSupport, dt, store)) return false;
        return this.state.equals(NpcAbilities.stateOf(store, ref, this.ability));
    }

    @Nullable
    @Override
    public InfoProvider getSensorInfo() {
        return null;
    }
}
