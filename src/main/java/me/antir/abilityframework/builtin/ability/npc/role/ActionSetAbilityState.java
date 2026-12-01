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

/**
 * Arms a stance through the mailbox: the transition's {@code OnExit}/{@code OnEnter} need the intent
 * system's command buffer.
 *
 * @see BuilderActionSetAbilityState
 */
public class ActionSetAbilityState extends ActionBase
{
    protected final String ability;
    protected final String state;

    public ActionSetAbilityState(@Nonnull BuilderActionSetAbilityState builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.ability = builder.getAbility(support);
        this.state = builder.getState(support);
    }

    @Override
    public boolean execute(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           @Nullable InfoProvider sensorInfo, double dt, @Nonnull Store<EntityStore> store)
    {
        super.execute(ref, executionSupport, sensorInfo, dt, store);
        if (this.ability == null || this.ability.isEmpty() || this.state == null || this.state.isEmpty()) return true;

        NpcCastIntent intent = store.ensureAndGetComponent(ref, NpcCastIntent.getComponentType());
        intent.armAbility = this.ability;
        intent.armState = this.state;
        return true;
    }
}
