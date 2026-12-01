package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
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
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.components.runtime.input.InputState;
import me.antir.abilityframework.builtin.ability.data.cast.MoveStates;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;

/**
 * The binding watcher behind {@link InputState}: resolves which root interaction each held input is
 * bound to this tick and feeds changes into that input's latch.
 *
 * <ul>
 * <li>Resolution must mirror {@code InteractionContext.getRootInteractionId} (override, carried block,
 *     held item, unarmed), or the latch would arm through the rebind it exists to catch. Deriving it
 *     here covers rebinds from anywhere (item swap, plugin override, picking up a block).</li>
 * <li>Players only: the echo is a client input artefact.</li>
 * </ul>
 */
public final class InputArmSystems
{
    private InputArmSystems() {}

    public static void register(ComponentRegistryProxy<EntityStore> registry) {
        registry.registerSystem(new Watch());
    }

    /** Folds one tick of binding observation into every player's latch. */
    public static final class Watch extends EntityTickingSystem<EntityStore>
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
            ComponentType<EntityStore, InputState> armType = InputState.getComponentType();
            if (armType == null) return;

            Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);

            InputState arm = store.getComponent(ref, armType);
            if (arm == null)
            {
                // First sight: attach, and read bindings next tick (that first read primes, not latches).
                // PendingAttach, not putComponent: a put would replace state other passes attached this tick.
                PendingAttach.attach(commandBuffer, ref, armType, InputState::new,
                    store.getExternalData().getWorld().getTick());
                return;
            }

            arm.advance(deltaTime);

            Interactions overrides = store.getComponent(ref, Interactions.getComponentType());
            Map<InteractionType, String> fallback = fallbackBindings(store, ref);
            // One read for every input; the same mask the movement guards read.
            int movementBits = MoveStates.bits(store, ref);

            for (InteractionType type : InputState.WATCHED)
                arm.observe(type, resolve(type, overrides, fallback), movementBits);

            arm.prime();
        }
    }

    /**
     * The root interaction id for one input: the {@code Interactions} override wins, and
     * {@code OverrideAll} binds unnamed inputs to nothing.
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
