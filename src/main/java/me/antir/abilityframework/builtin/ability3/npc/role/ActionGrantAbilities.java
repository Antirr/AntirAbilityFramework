package me.antir.abilityframework.builtin.ability3.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.ActionBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilityIntent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Queues the grants on the intent mailbox; the intent system learns them deferred. */
public class ActionGrantAbilities extends ActionBase
{
    protected final String[] abilities;
    protected final int level;

    public ActionGrantAbilities(@Nonnull BuilderActionGrantAbilities builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.abilities = builder.getAbilities(support);
        this.level = builder.getLevel(support);
    }

    @Override
    public boolean execute(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           @Nullable InfoProvider sensorInfo, double dt, @Nonnull Store<EntityStore> store)
    {
        super.execute(ref, executionSupport, sensorInfo, dt, store);
        if (abilities.length == 0) return true;
        store.ensureAndGetComponent(ref, NpcAbilityIntent.getComponentType()).queueGrants(abilities, level);
        return true;
    }
}
