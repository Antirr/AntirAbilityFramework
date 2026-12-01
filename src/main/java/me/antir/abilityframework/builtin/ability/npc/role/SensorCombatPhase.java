package me.antir.abilityframework.builtin.ability.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.SensorBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.npc.CombatPhase;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Matches while the combat phase is within range. @see BuilderSensorCombatPhase */
public class SensorCombatPhase extends SensorBase
{
    protected final int min;
    protected final int max;

    public SensorCombatPhase(@Nonnull BuilderSensorCombatPhase builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.min = builder.getMin(support);
        this.max = builder.getMax(support);
    }

    @Override
    public boolean matches(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           double dt, @Nonnull Store<EntityStore> store)
    {
        if (!super.matches(ref, executionSupport, dt, store)) return false;
        int phase = CombatPhase.of(store, ref);
        return phase >= this.min && phase <= this.max;
    }

    @Nullable
    @Override
    public InfoProvider getSensorInfo() {
        return null;
    }
}
