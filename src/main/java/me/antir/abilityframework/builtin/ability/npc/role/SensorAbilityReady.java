package me.antir.abilityframework.builtin.ability.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.SensorBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.npc.NpcAbilities;
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Matches while an ability press would pass every cast gate. The probe dispatches through the store,
 * legal only because the behaviour tree runs from a plain {@code TickingSystem} without the processing lock.
 *
 * @see BuilderSensorAbilityReady
 */
public class SensorAbilityReady extends SensorBase
{
    protected final String ability;
    protected final String move;
    protected final String bar;
    protected final int input;
    protected final int slot;
    protected final boolean forced;
    protected final boolean whileCasting;

    public SensorAbilityReady(@Nonnull BuilderSensorAbilityReady builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.ability = builder.getAbility(support);
        this.move = builder.getMove(support);
        this.bar = builder.getBar(support);
        this.input = Inputs.indexOf(builder.getInput(support));
        this.slot = builder.getSlot(support);
        this.forced = builder.getForced(support);
        this.whileCasting = builder.getWhileCasting(support);
    }

    @Override
    public boolean matches(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           double dt, @Nonnull Store<EntityStore> store)
    {
        if (!super.matches(ref, executionSupport, dt, store)) return false;
        if (!this.whileCasting && NpcAbilities.isBusy(store, ref)) return false;

        return NpcAbilities.isReady(store, store, ref,
            this.ability == null || this.ability.isEmpty() ? null : this.ability,
            this.bar == null || this.bar.isEmpty() ? null : this.bar,
            this.slot >= 0 ? this.slot : NpcCastIntent.AI_SLOT,
            this.input,
            this.move == null || this.move.isEmpty() ? null : this.move,
            this.forced);
    }

    @Nullable
    @Override
    public InfoProvider getSensorInfo() {
        return null;
    }
}
