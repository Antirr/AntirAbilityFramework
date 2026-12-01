package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.Interactions;
import com.hypixel.hytale.server.core.modules.interaction.components.CarriedBlock;
import com.hypixel.hytale.server.core.modules.interaction.interaction.UnarmedInteractions;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;

/**
 * The binding watcher behind {@link InputArm}: resolves which root interaction each held input is
 * actually bound to this tick and feeds the change into that input's latch.
 *
 * <p>Resolution mirrors {@code InteractionContext.getRootInteractionId} exactly — {@code Interactions}
 * override, then carried block, then held item, then the unarmed set — and that is the point. The
 * latch has to see a rebind the same way the client does, or it would arm through the very change it
 * exists to catch. Deriving it here rather than having each rebinding system report in also means the
 * latch covers rebinds this framework knows nothing about: an item swap, a content plugin's override,
 * picking up a block.
 *
 * <p>Players only. The echo is a client input artefact; an NPC has no held key and no prediction.
 */
public final class InputArmSystem extends EntityTickingSystem<EntityStore>
{
    @Nonnull
    private static final Query<EntityStore> QUERY = PlayerRef.getComponentType();

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return QUERY;
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);

        InputArm arm = store.getComponent(ref, InputArm.getComponentType());
        if (arm == null)
        {
            // First sight — attach and pick the bindings up next tick, once the buffer flushes. That
            // first observation primes rather than latches, so joining with a key held costs nothing.
            commandBuffer.addComponent(ref, InputArm.getComponentType(), new InputArm());
            return;
        }

        arm.advance(deltaTime);

        Interactions overrides = store.getComponent(ref, Interactions.getComponentType());
        Map<InteractionType, String> fallback = fallbackBindings(store, ref);
        // One read for every input rather than per-input, and the same mask the movement doors read.
        int movementBits = Variants.movementBits(store, ref);

        for (InteractionType type : InputArm.WATCHED)
            arm.observe(type, resolve(type, overrides, fallback), movementBits);

        arm.prime();
    }

    /**
     * The root interaction id in effect for one input, in the engine's own precedence: the entity's
     * {@code Interactions} override wins, and an override marked {@code OverrideAll} means an input it
     * does not name is bound to NOTHING rather than falling through to the item.
     */
    @Nullable
    private static String resolve(InteractionType type, @Nullable Interactions overrides,
                                  @Nullable Map<InteractionType, String> fallback)
    {
        if (overrides != null)
        {
            String id = overrides.getInteractionId(type);
            if (id != null) return id;
            if (overrides.isOverrideAll()) return null;
        }
        return fallback != null ? fallback.get(type) : null;
    }

    /**
     * What the input would resolve to with no override: the carried block's carry set while carrying,
     * the held item's own set while holding one, the unarmed set otherwise.
     */
    @Nullable
    private static Map<InteractionType, String> fallbackBindings(Store<EntityStore> store, Ref<EntityStore> ref)
    {
        ItemStack held = InventoryComponent.getItemInHand(store, ref);
        if (ItemStack.isEmpty(held)) return unarmed();

        CarriedBlock carried = store.getComponent(ref, CarriedBlock.getComponentType());
        if (carried != null)
        {
            String carriedId = carried.getCarriedItemId();
            if (carriedId == null) return unarmed();
            Item carriedItem = Item.getAssetMap().getAsset(carriedId);
            return carriedItem != null ? carriedItem.getCarryInteractions() : null;
        }

        Item item = held.getItem();
        return item != null ? item.getInteractions() : null;
    }

    @Nullable
    private static Map<InteractionType, String> unarmed()
    {
        UnarmedInteractions set = UnarmedInteractions.getAssetMap().getAsset(UnarmedInteractions.DEFAULT_UNARMED_ID);
        return set != null ? set.getInteractions() : null;
    }
}
