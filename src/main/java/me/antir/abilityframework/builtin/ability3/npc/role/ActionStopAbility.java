package me.antir.abilityframework.builtin.ability3.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.ActionBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilities;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilityIntent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Cancels a matching charge session (no cast) and/or completes matching channels. */
public class ActionStopAbility extends ActionBase
{
    protected final String ability;
    protected final boolean stopCharge;
    protected final boolean stopChannels;

    public ActionStopAbility(@Nonnull BuilderActionStopAbility builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.ability = builder.getAbility(support);
        this.stopCharge = builder.getStopCharge(support);
        this.stopChannels = builder.getStopChannels(support);
    }

    @Override
    public boolean execute(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           @Nullable InfoProvider sensorInfo, double dt, @Nonnull Store<EntityStore> store)
    {
        super.execute(ref, executionSupport, sensorInfo, dt, store);
        if (stopCharge)
        {
            NpcAbilityIntent intent = store.getComponent(ref, NpcAbilityIntent.getComponentType());
            if (intent != null && intent.isActive()
                && (ability.isEmpty() || ability.equalsIgnoreCase(intent.abilityId)))
            {
                if (intent.fromCae) NpcAbilities.completeCaePending(store, ref);
                intent.clear();
            }
        }
        if (stopChannels)
            NpcAbilities.endChannels(store, ref, ability, store.getExternalData().getWorld().getTick());
        return true;
    }
}
