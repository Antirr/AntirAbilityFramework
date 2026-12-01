package me.antir.abilityframework.builtin.ability.npc.role;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.SensorBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Matches while an ability data key is set. @see BuilderSensorAbilityFlag */
public class SensorAbilityFlag extends SensorBase
{
    protected final String key;
    protected final double minValue;
    protected final int targetSlot;

    /** Lazily: an ability file may register its key after the role assets build. */
    private DataKey resolved;
    private boolean looked;

    public SensorAbilityFlag(@Nonnull BuilderSensorAbilityFlag builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.key = builder.getKey(support);
        this.minValue = builder.getMinValue(support);
        this.targetSlot = builder.getTargetSlot(support);
    }

    @Override
    public boolean matches(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           double dt, @Nonnull Store<EntityStore> store)
    {
        if (!super.matches(ref, executionSupport, dt, store)) return false;

        if (!this.looked)
        {
            this.resolved = AbilityVocabulary.key(this.key);
            this.looked = this.resolved != null;
        }
        if (this.resolved == null) return false;

        Ref<EntityStore> subject = ref;
        if (this.targetSlot >= 0)
        {
            subject = executionSupport.getMarkedEntitySupport().getMarkedEntityRef(this.targetSlot);
            if (subject == null || !subject.isValid()) return false;
        }
        float value = AbilityApi.dataValue(store, subject, this.resolved);
        // Unauthored MinValue: a non-zero test (a negative value is still set).
        return this.minValue <= 0.0 ? value != 0.0f : value >= this.minValue;
    }

    @Nullable
    @Override
    public InfoProvider getSensorInfo() {
        return null;
    }
}
