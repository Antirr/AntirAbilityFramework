package me.antir.abilityframework.builtin.ability.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.SensorBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDefs;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Matches while a mark is worn. @see BuilderSensorMarked */
public class SensorMarked extends SensorBase
{
    private static final int UNRESOLVED = Integer.MIN_VALUE;

    protected final String marker;
    protected final float minStrength;
    protected final int targetSlot;

    private int markerId = UNRESOLVED;
    private AbilityVocabulary.ComponentSpec<?> component;
    private boolean componentLooked;

    public SensorMarked(@Nonnull BuilderSensorMarked builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.marker = builder.getMarker(support);
        this.minStrength = (float) builder.getMinStrength(support);
        this.targetSlot = builder.getTargetSlot(support);
    }

    @Override
    public boolean matches(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           double dt, @Nonnull Store<EntityStore> store)
    {
        if (!super.matches(ref, executionSupport, dt, store)) return false;

        Ref<EntityStore> subject = ref;
        if (this.targetSlot >= 0)
        {
            subject = executionSupport.getMarkedEntitySupport().getMarkedEntityRef(this.targetSlot);
            if (subject == null || !subject.isValid()) return false;
        }

        if (this.markerId == UNRESOLVED) this.markerId = MarkerDefs.idOf(this.marker);
        if (this.markerId >= 0)
        {
            float strength = Marks.strength(store, subject, this.markerId,
                store.getExternalData().getWorld().getTick());
            // Absent: fall through so a Java marker with the same name is still reachable.
            if (strength > 0.0f) return strength >= this.minStrength;
        }

        if (!this.componentLooked)
        {
            this.component = AbilityVocabulary.component(this.marker);
            this.componentLooked = this.component != null;
        }
        return this.component != null && store.getComponent(subject, this.component.type()) != null;
    }

    @Nullable
    @Override
    public InfoProvider getSensorInfo() {
        return null;
    }
}
