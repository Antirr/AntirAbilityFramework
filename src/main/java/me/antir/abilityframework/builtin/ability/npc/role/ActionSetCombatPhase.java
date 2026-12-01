package me.antir.abilityframework.builtin.ability.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.ActionBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.npc.CombatPhase;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Raises (or resets) the combat phase latch. @see BuilderActionSetCombatPhase */
public class ActionSetCombatPhase extends ActionBase
{
    protected final int phase;
    protected final boolean reset;

    public ActionSetCombatPhase(@Nonnull BuilderActionSetCombatPhase builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.phase = Math.max(CombatPhase.FIRST, builder.getPhase(support));
        this.reset = builder.getReset(support);
    }

    @Override
    public boolean execute(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           @Nullable InfoProvider sensorInfo, double dt, @Nonnull Store<EntityStore> store)
    {
        super.execute(ref, executionSupport, sensorInfo, dt, store);

        // Legal here: role trees tick outside the processing lock.
        CombatPhase latch = store.ensureAndGetComponent(ref, CombatPhase.getComponentType());
        if (this.reset) latch.phase = this.phase;
        else latch.raise(this.phase);
        return true;
    }
}
