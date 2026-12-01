package me.antir.abilityframework.builtin.ability.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.SensorBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Matches while this NPC is holding an ability button down. @see BuilderSensorAbilityCharging */
public class SensorAbilityCharging extends SensorBase
{
    protected final String ability;
    protected final float minHeldSeconds;

    public SensorAbilityCharging(@Nonnull BuilderSensorAbilityCharging builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.ability = builder.getAbility(support);
        this.minHeldSeconds = (float) builder.getMinHeldSeconds(support);
    }

    @Override
    public boolean matches(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           double dt, @Nonnull Store<EntityStore> store)
    {
        if (!super.matches(ref, executionSupport, dt, store)) return false;

        NpcCastIntent intent = store.getComponent(ref, NpcCastIntent.getComponentType());
        if (intent == null || !intent.isHolding()) return false;
        if (this.ability != null && !this.ability.isEmpty() && !this.ability.equalsIgnoreCase(intent.abilityId)) return false;
        return intent.heldSeconds >= this.minHeldSeconds;
    }

    @Nullable
    @Override
    public InfoProvider getSensorInfo() {
        return null;
    }
}
