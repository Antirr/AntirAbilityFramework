package me.antir.abilityframework.builtin.ability.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.SensorBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.npc.AreaReads;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Matches while a matching construct is standing nearby. @see BuilderSensorConstructActive */
public class SensorConstructActive extends SensorBase
{
    private static final int UNRESOLVED = Integer.MIN_VALUE;

    protected final String construct;
    protected final AreaReads.Owner owner;
    protected final double range;
    protected final double minAgeSeconds;
    protected final int targetSlot;

    /** Lazily: the construct store may load after the role assets build. */
    private int definition = UNRESOLVED;

    public SensorConstructActive(@Nonnull BuilderSensorConstructActive builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.construct = builder.getConstruct(support);
        this.owner = AreaReads.Owner.of(builder.getOwner(support));
        this.range = builder.getRange(support);
        this.minAgeSeconds = builder.getMinAgeSeconds(support);
        this.targetSlot = builder.getTargetSlot(support);
    }

    @Override
    public boolean matches(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           double dt, @Nonnull Store<EntityStore> store)
    {
        if (!super.matches(ref, executionSupport, dt, store)) return false;
        if (this.definition == UNRESOLVED) this.definition = AreaReads.definitionOf(this.construct);

        Ref<EntityStore> target = this.targetSlot >= 0
            ? executionSupport.getMarkedEntitySupport().getMarkedEntityRef(this.targetSlot) : null;
        return AreaReads.constructActive(store, ref, target, this.definition, this.owner,
            this.range, this.minAgeSeconds);
    }

    @Nullable
    @Override
    public InfoProvider getSensorInfo() {
        return null;
    }
}
