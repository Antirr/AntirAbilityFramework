package me.antir.abilityframework.builtin.ability3.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.SensorBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability3.core.query.EntityScan;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilities;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Matches when another entity (player or NPC) is charging / channeling / running a
 * matching ability — either the marked target in {@code TargetSlot}, or anyone within
 * {@code Range}. The reaction primitive behind "he's opening his domain" branches.
 */
public class SensorAbilityActivity extends SensorBase
{
    protected final String ability;
    protected final int tagIndex;
    protected final int phaseMask;
    protected final double range;
    protected final int targetSlot;
    protected final boolean includeSelf;
    protected final boolean self;

    public SensorAbilityActivity(@Nonnull BuilderSensorAbilityActivity builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.ability = builder.getAbility(support);
        String tag = builder.getTag(support);
        this.tagIndex = tag.isEmpty() ? -1 : Tags.intern(tag);
        this.phaseMask = NpcAbilities.phaseMaskOf(builder.getPhase(support));
        this.range = builder.getRange(support);
        this.targetSlot = builder.getTargetSlot(support);
        this.includeSelf = builder.getIncludeSelf(support);
        this.self = builder.getSelf(support);
    }

    @Override
    public boolean matches(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           double dt, @Nonnull Store<EntityStore> store)
    {
        if (!super.matches(ref, executionSupport, dt, store)) return false;
        if (self) return NpcAbilities.activityMatches(store, ref, ability, tagIndex, phaseMask);
        if (targetSlot >= 0)
        {
            Ref<EntityStore> target = executionSupport.getMarkedEntitySupport().getMarkedEntityRef(targetSlot);
            if (target == null || !target.isValid()) return false;
            return NpcAbilities.activityMatches(store, target, ability, tagIndex, phaseMask);
        }
        TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
        if (transform == null) return false;
        Vector3d center = new Vector3d(transform.getPosition());
        List<Ref<EntityStore>> nearby = new ArrayList<>();
        EntityScan.nearby(store, center, range, EntityScan.Scope.Tangible, nearby);
        for (int i = 0; i < nearby.size(); i++)
        {
            Ref<EntityStore> candidate = nearby.get(i);
            if (!includeSelf && AbilityContext.sameEntity(candidate, ref)) continue;
            if (NpcAbilities.activityMatches(store, candidate, ability, tagIndex, phaseMask)) return true;
        }
        return false;
    }

    @Nullable
    @Override
    public InfoProvider getSensorInfo() {
        return null;
    }
}
