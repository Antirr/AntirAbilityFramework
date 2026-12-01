package me.antir.abilityframework.builtin.itemExtension.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.asset.type.item.config.metadata.ItemDisplayMetadata;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.event.events.ecs.InventoryChangeEvent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Auto-applies compiled extension display to a player's items as they enter or change a container.
 * {@link InventoryChangeEvent} is a normal entity-targeted EcsEvent ({@code InventorySystems} fires
 * it with {@code commandBuffer.invoke(ref, event)} on the owning player, and the engine's own
 * listener {@code PlayerInventoryChangeEventSystem} is likewise an {@link EntityEventSystem}) — so
 * this listens per-entity, scoped to players.
 *
 * <p>On each change it folds every extension-carrying stack in the changed container through
 * {@link ItemExtensions#applyDisplay} and writes the resulting {@link ItemDisplayMetadata}, which is
 * what the client tooltip renders — making {@code IItemExtension.transform*} take effect without any
 * per-give wiring.
 *
 * <p>Only PER-STACK data lands here. Item-type extension display is baked into the item's translation
 * keys at asset load by {@code ItemTypeDisplayBake}, so it already shows on every item everywhere and
 * {@code applyDisplay} leaves a stack with no override of its own untouched — this pass costs a
 * metadata probe per slot and no writes for an ordinary inventory.
 *
 * <p><b>Termination rests entirely on {@code applyDisplay} returning the SAME stack instance when
 * nothing changed</b>, not on the {@link ThreadLocal} below. Our {@code setItemStackForSlot} queues a
 * container change that {@code InventorySystems.InventoryChangeEventSystem} — an
 * {@code EntityTickingSystem} — turns into an {@code InventoryChangeEvent} on a LATER tick, so the
 * guard (which only spans one call stack) never sees the re-fire. Any writer here that mints a fresh
 * stack unconditionally re-arms its own trigger and writes once per tick forever; this is what a
 * "skip stacks that already carry display metadata" shortcut used to hide, at the cost of never
 * refreshing a stack after its item's {@code Extensions} block was re-authored.
 */
public class ItemDisplaySystem extends EntityEventSystem<EntityStore, InventoryChangeEvent>
{
    private static final ThreadLocal<Boolean> STAMPING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public ItemDisplaySystem()
    {
        super(InventoryChangeEvent.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery()
    {
        return Player.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull InventoryChangeEvent event)
    {
        if (STAMPING.get()) return;

        ItemContainer container = event.getItemContainer();
        STAMPING.set(Boolean.TRUE);
        try
        {
            short capacity = container.getCapacity();
            for (short slot = 0; slot < capacity; slot++)
            {
                ItemStack stack = container.getItemStack(slot);
                if (stack == null) continue;

                ItemStack stamped = ItemExtensions.applyDisplay(stack);
                if (stamped != stack) container.setItemStackForSlot(slot, stamped);
            }
        }
        finally
        {
            STAMPING.set(Boolean.FALSE);
        }
    }
}
