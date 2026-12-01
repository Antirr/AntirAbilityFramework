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

/** Queues gated moves to be opened once the abilities holding them are learned. @see BuilderActionUnlockMoves */
public class ActionUnlockMoves extends ActionBase
{
    protected final String[] moves;

    public ActionUnlockMoves(@Nonnull BuilderActionUnlockMoves builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.moves = builder.getMoves(support);
    }

    @Override
    public boolean execute(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           @Nullable InfoProvider sensorInfo, double dt, @Nonnull Store<EntityStore> store)
    {
        super.execute(ref, executionSupport, sensorInfo, dt, store);
        if (this.moves == null || this.moves.length == 0) return true;

        NpcCastIntent intent = store.ensureAndGetComponent(ref, NpcCastIntent.getComponentType());
        intent.queueUnlockMoves(this.moves);
        return true;
    }
}
