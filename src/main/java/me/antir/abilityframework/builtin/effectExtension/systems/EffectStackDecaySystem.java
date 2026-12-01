package me.antir.abilityframework.builtin.effectExtension.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import me.antir.abilityframework.builtin.effectExtension.api.EffectStacks;
import me.antir.abilityframework.builtin.effectExtension.components.EffectStacksComponent;
import me.antir.abilityframework.builtin.effectExtension.data.StackingExtension;

import javax.annotation.Nonnull;

/**
 * Ages stacks off. Without this a {@code TriggerAt} threshold would mean "three hits ever" rather
 * than "three hits in quick succession" — a player chipped once a minute would eventually be poisoned
 * by accumulated history.
 *
 * <p>Staggered across carriers ({@value #SWEEP_INTERVAL_TICKS}-tick period, offset by entity index)
 * so a crowded world doesn't sweep every stack holder on the same tick. Scoped to the stacks
 * component, so entities that have never been stacked are never touched.
 */
public final class EffectStackDecaySystem extends EntityTickingSystem<EntityStore>
{
    private static final int SWEEP_INTERVAL_TICKS = 10;

    private final Query<EntityStore> query = Archetype.of(EffectStacksComponent.getComponentType());

    @Override
    public Query<EntityStore> getQuery() {
        return query;
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        long tick = store.getExternalData().getWorld().getTick();
        if ((tick + entityIdx) % SWEEP_INTERVAL_TICKS != 0) return;

        Ref<EntityStore> ref = archetypeChunk.getReferenceTo(entityIdx);
        EffectStacksComponent stacks = commandBuffer.getComponent(ref, EffectStacksComponent.getComponentType());
        if (stacks == null || stacks.isEmpty()) return;

        // A component just off disk carries REMAINING ticks; make them absolute before comparing.
        // Also the reference point the codec subtracts from, so keep it fresh on every sweep.
        stacks.rebase(tick);
        stacks.stampTick(tick);

        // Collect first: the decay below mutates the same map we'd otherwise be iterating.
        LongList due = null;
        for (Long2IntMap.Entry entry : stacks.raw().long2IntEntrySet())
        {
            long key = entry.getLongKey();
            long decayAt = stacks.getDecayAt(EffectStacksComponent.effectIndexOf(key), EffectStacksComponent.slotOf(key));
            if (decayAt > 0L && tick >= decayAt)
            {
                if (due == null) due = new LongArrayList();
                due.add(key);
            }
        }
        if (due == null) return;

        for (int i = 0; i < due.size(); i++)
        {
            long key = due.getLong(i);
            int effectIndex = EffectStacksComponent.effectIndexOf(key);
            int slot = EffectStacksComponent.slotOf(key);

            int remaining = stacks.get(effectIndex, slot) - 1;
            stacks.set(effectIndex, slot, remaining);

            if (remaining > 0)
            {
                StackingExtension cfg = EffectStacks.config(effectIndex);
                stacks.setDecayAt(effectIndex, slot, tick + EffectStacks.decayTicks(store, cfg));
            }
        }

        // Nothing left to age — drop the component so the query stops visiting this entity.
        if (stacks.isEmpty())
        {
            commandBuffer.tryRemoveComponent(ref, EffectStacksComponent.getComponentType());
        }
    }
}
