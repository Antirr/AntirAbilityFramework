package me.antir.abilityframework.builtin.ability.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.ActionBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Starts or replaces an ability press on the mailbox. @see BuilderActionCastAbility */
public class ActionCastAbility extends ActionBase
{
    protected final String ability;
    protected final String move;
    protected final String state;
    protected final String bar;
    protected final int input;
    protected final int slot;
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
        this.state = builder.getState(support);
        this.bar = builder.getBar(support);
        this.input = Inputs.indexOf(builder.getInput(support));
        this.slot = builder.getSlot(support);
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

        NpcCastIntent intent = store.ensureAndGetComponent(ref, NpcCastIntent.getComponentType());
        if (this.hold)
            intent.begin(NpcCastIntent.MODE_HOLD, this.ability, 0.0f, this.maxChargeSeconds, this.forced, false);
        else if (this.chargeSeconds > 0.0f)
            intent.begin(NpcCastIntent.MODE_TIMED, this.ability, this.chargeSeconds, 0.0f, this.forced, false);
        else
            intent.begin(NpcCastIntent.MODE_TAP, this.ability, 0.0f, 0.0f, this.forced, false);

        intent.move = this.move;
        intent.state = this.state;
        intent.bar = this.bar;
        intent.input = this.input;
        intent.slot = this.slot >= 0 ? this.slot : NpcCastIntent.AI_SLOT;

        // The intent system snaps body and head onto this target every tick of the session.
        if (this.targetSlot >= 0)
        {
            Ref<EntityStore> target = executionSupport.getMarkedEntitySupport().getMarkedEntityRef(this.targetSlot);
            if (target != null && target.isValid()) intent.targetRef = target;
        }
        return true;
    }
}
