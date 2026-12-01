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

/** Matches while this NPC (or a marked target) stands inside matching areas. @see BuilderSensorInsideArea */
public class SensorInsideArea extends SensorBase
{
    private static final int UNRESOLVED = Integer.MIN_VALUE;

    protected final String construct;
    protected final AreaReads.Owner owner;
    protected final int minAreas;
    protected final int maxAreas;
    protected final double range;
    protected final double minAgeSeconds;
    protected final int ofSlot;
    protected final int ownerSlot;

    private int definition = UNRESOLVED;

    public SensorInsideArea(@Nonnull BuilderSensorInsideArea builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.construct = builder.getConstruct(support);
        this.owner = AreaReads.Owner.of(builder.getOwner(support));
        this.minAreas = builder.getMinAreas(support);
        this.maxAreas = builder.getMaxAreas(support);
        this.range = builder.getRange(support);
        this.minAgeSeconds = builder.getMinAgeSeconds(support);
        this.ofSlot = builder.getOfSlot(support);
        this.ownerSlot = builder.getTargetSlot(support);
    }

    @Override
    public boolean matches(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           double dt, @Nonnull Store<EntityStore> store)
    {
        if (!super.matches(ref, executionSupport, dt, store)) return false;
        if (this.definition == UNRESOLVED) this.definition = AreaReads.definitionOf(this.construct);

        Ref<EntityStore> subject = ref;
        if (this.ofSlot >= 0)
        {
            subject = executionSupport.getMarkedEntitySupport().getMarkedEntityRef(this.ofSlot);
            if (subject == null || !subject.isValid()) return false;
        }

        Ref<EntityStore> target = this.ownerSlot >= 0
            ? executionSupport.getMarkedEntitySupport().getMarkedEntityRef(this.ownerSlot) : null;

        int count = AreaReads.areasContaining(store, ref, subject, target, this.definition, this.owner, this.range, this.minAgeSeconds);
        return count >= this.minAreas && count <= this.maxAreas;
    }

    @Nullable
    @Override
    public InfoProvider getSensorInfo() {
        return null;
    }
}
