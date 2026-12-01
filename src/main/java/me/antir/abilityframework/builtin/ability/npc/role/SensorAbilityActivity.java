package me.antir.abilityframework.builtin.ability.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.SensorBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.npc.NpcAbilities;
import me.antir.abilityframework.data.Tags;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Matches while a matching cast is running on this NPC or a marked target. @see BuilderSensorAbilityActivity */
public class SensorAbilityActivity extends SensorBase
{
    protected final String ability;
    protected final int tagIndex;
    protected final int phaseTag;
    protected final float minProgress;
    protected final float maxProgress;
    protected final int targetSlot;

    public SensorAbilityActivity(@Nonnull BuilderSensorAbilityActivity builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.ability = builder.getAbility(support);

        String tag = builder.getTag(support);
        this.tagIndex = tag == null || tag.isEmpty() ? -1 : Tags.indexOf(tag);

        String phase = builder.getPhase(support);
        this.phaseTag = phase == null || phase.isEmpty()
            ? NpcAbilities.ANY_PHASE : AbilityCast.Duration.TAGS.indexOf(phase);

        this.minProgress = (float) builder.getMinProgress(support);
        this.maxProgress = (float) builder.getMaxProgress(support);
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
        return NpcAbilities.activityMatches(store, subject, this.ability, this.tagIndex,
            this.phaseTag, this.minProgress, this.maxProgress);
    }

    @Nullable
    @Override
    public InfoProvider getSensorInfo() {
        return null;
    }
}
