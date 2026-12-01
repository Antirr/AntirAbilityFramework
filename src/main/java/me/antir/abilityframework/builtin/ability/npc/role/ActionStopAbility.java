package me.antir.abilityframework.builtin.ability.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.ActionBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Cancels a held press and/or interrupts a running cast. @see BuilderActionStopAbility */
public class ActionStopAbility extends ActionBase
{
    protected final String ability;
    protected final boolean cancel;
    protected final boolean interrupt;
    protected final boolean force;

    public ActionStopAbility(@Nonnull BuilderActionStopAbility builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.ability = builder.getAbility(support);
        this.cancel = builder.getCancel(support);
        this.interrupt = builder.getInterrupt(support);
        this.force = builder.getForce(support);
    }

    @Override
    public boolean execute(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           @Nullable InfoProvider sensorInfo, double dt, @Nonnull Store<EntityStore> store)
    {
        super.execute(ref, executionSupport, sensorInfo, dt, store);

        String filter = this.ability != null ? this.ability : "";
        NpcCastIntent intent = store.ensureAndGetComponent(ref, NpcCastIntent.getComponentType());

        if (this.cancel && intent.isActive() && (filter.isEmpty() || filter.equalsIgnoreCase(intent.abilityId)))
        {
            intent.cancelRequested = true;
            if (!intent.pressed) intent.clear();
        }

        if (this.interrupt)
        {
            intent.interruptRequested = true;
            intent.interruptAbility = filter;
            intent.interruptForce = this.force;
        }
        return true;
    }
}
