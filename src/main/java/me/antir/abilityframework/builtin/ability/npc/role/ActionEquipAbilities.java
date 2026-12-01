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

/** Queues a bar's worth of slotting onto the mailbox. @see BuilderActionEquipAbilities */
public class ActionEquipAbilities extends ActionBase
{
    protected final String bar;
    protected final int capacity;
    protected final int slotBase;
    protected final String[] abilities;
    protected final boolean active;

    public ActionEquipAbilities(@Nonnull BuilderActionEquipAbilities builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.bar = builder.getBar(support);
        this.abilities = builder.getAbilities(support);
        this.slotBase = Math.max(0, builder.getFirstSlot(support));
        this.capacity = Math.max(this.slotBase + (this.abilities != null ? this.abilities.length : 0),
            builder.getCapacity(support));
        this.active = builder.getActive(support);
    }

    @Override
    public boolean execute(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           @Nullable InfoProvider sensorInfo, double dt, @Nonnull Store<EntityStore> store)
    {
        super.execute(ref, executionSupport, sensorInfo, dt, store);
        if (this.abilities == null || this.abilities.length == 0) return true;

        NpcCastIntent intent = store.ensureAndGetComponent(ref, NpcCastIntent.getComponentType());
        intent.queueEquips(this.bar, this.capacity, this.slotBase, this.abilities);
        if (this.active && this.bar != null && !this.bar.isEmpty()) intent.equipActiveBar = this.bar;
        return true;
    }
}
