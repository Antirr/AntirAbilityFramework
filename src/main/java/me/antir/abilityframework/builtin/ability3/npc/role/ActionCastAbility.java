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

/**
 * Starts (or replaces) an {@link NpcAbilityIntent} cast session; the intent system
 * fires the actual request on the deferred lane. See {@link BuilderActionCastAbility}.
 */
public class ActionCastAbility extends ActionBase
{
    protected final String ability;
    protected final String move;
    protected final float chargeSeconds;
    protected final boolean hold;
    protected final float maxChargeSeconds;
    protected final boolean forced;
    protected final int targetSlot;

    public ActionCastAbility(@Nonnull BuilderActionCastAbility builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.ability = builder.getAbility(support);
        this.move = builder.getMove(support);
        this.chargeSeconds = (float) builder.getChargeSeconds(support);
        this.hold = builder.getHold(support);
        this.maxChargeSeconds = (float) builder.getMaxChargeSeconds(support);
        this.forced = builder.getForced(support);
        this.targetSlot = builder.getTargetSlot(support);
    }

    @Override
    public boolean execute(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           @Nullable InfoProvider sensorInfo, double dt, @Nonnull Store<EntityStore> store)
    {
        super.execute(ref, executionSupport, sensorInfo, dt, store);
        NpcAbilityIntent intent = store.ensureAndGetComponent(ref, NpcAbilityIntent.getComponentType());
        if (hold)
            intent.begin(NpcAbilityIntent.MODE_HOLD, ability, 0.0f, maxChargeSeconds, forced, false);
        else if (chargeSeconds > 0.0f)
            intent.begin(NpcAbilityIntent.MODE_TIMED, ability, chargeSeconds, 0.0f, forced, false);
        else
            intent.begin(NpcAbilityIntent.MODE_INSTANT, ability, 0.0f, 0.0f, forced, false);
        intent.moveName = move;
        // Aim seam: the intent system snaps body+head onto targetRef every session tick and
        // right before the cast fires — without this, role-tree casts launch wherever the
        // NPC happens to be looking.
        if (targetSlot >= 0)
        {
            Ref<EntityStore> target = executionSupport.getMarkedEntitySupport().getMarkedEntityRef(targetSlot);
            if (target != null && target.isValid()) intent.targetRef = target;
        }
        return true;
    }
}
