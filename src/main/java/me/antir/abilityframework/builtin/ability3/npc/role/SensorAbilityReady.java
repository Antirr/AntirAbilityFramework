package me.antir.abilityframework.builtin.ability3.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.SensorBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilities;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Matches when the ability passes the universal cast gates right now. */
public class SensorAbilityReady extends SensorBase
{
    protected final String ability;
    protected final String move;
    protected final boolean forced;

    public SensorAbilityReady(@Nonnull BuilderSensorAbilityReady builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.ability = builder.getAbility(support);
        this.move = builder.getMove(support);
        this.forced = builder.getForced(support);
    }

    @Override
    public boolean matches(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           double dt, @Nonnull Store<EntityStore> store)
    {
        if (!super.matches(ref, executionSupport, dt, store)) return false;
        return NpcAbilities.isReady(store, ref, ability, move, forced);
    }

    @Nullable
    @Override
    public InfoProvider getSensorInfo() {
        return null;
    }
}
