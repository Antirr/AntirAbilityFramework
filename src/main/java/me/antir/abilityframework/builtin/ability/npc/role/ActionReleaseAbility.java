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

/** Lets go of the button this NPC is holding. @see BuilderActionReleaseAbility */
public class ActionReleaseAbility extends ActionBase
{
    protected final String ability;

    public ActionReleaseAbility(@Nonnull BuilderActionReleaseAbility builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.ability = builder.getAbility(support);
    }

    @Override
    public boolean execute(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           @Nullable InfoProvider sensorInfo, double dt, @Nonnull Store<EntityStore> store)
    {
        super.execute(ref, executionSupport, sensorInfo, dt, store);

        NpcCastIntent intent = store.getComponent(ref, NpcCastIntent.getComponentType());
        if (intent == null || !intent.isHolding()) return true;
        if (this.ability != null && !this.ability.isEmpty() && !this.ability.equalsIgnoreCase(intent.abilityId)) return true;

        intent.releaseRequested = true;
        return true;
    }
}
