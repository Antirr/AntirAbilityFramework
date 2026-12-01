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
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.RootInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.components.runtime.input.InputState;

import javax.annotation.Nonnull;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gives a held item back the {@code Ability2}/{@code Ability3} keys the engine takes off it.
 *
 * <ul>
 * <li>Engine quirk: {@code InteractionContext.forInteraction} special-cases those two keys when
 *     anything is in hand, resolving them against the ability bench (section {@code -11}) instead of
 *     the held item. With a rune on the bench the key casts the rune; with an empty bench the chain is
 *     cancelled ("Missing root interaction", FINE) and the key is dead.</li>
 * <li>The fix uses the engine's own precedence: the entity's {@code Interactions} component is read
 *     before the {@code -11} branch, so the item's own authored roots are installed there.</li>
 * <li>The item's own map is the answer ({@link #takeover}), so no second table can drift from it.</li>
 * <li>Only roots leading into a framework interaction are claimed: {@code Item} fills gaps from
 *     {@code UnarmedInteractions}, and an ordinary weapon's keys are not ours to change.</li>
 * <li>Only while the item is held. {@link InputState} records what this system installed; only those
 *     ids are cleared, and an override someone else put on the key first wins.</li>
 * </ul>
 */
public final class InputTakeoverSystems
{
    /** Interactions this plugin defined, by package: what makes a root one of the kit's. */
    private static final String FRAMEWORK_PACKAGE = "me.antir.abilityframework.";

    /**
     * Per item, the root to install for each of {@link InputState#STOLEN}, null where the item has
     * nothing of ours. Cached: a property of the asset, otherwise asked per player per tick.
     */
    private static final Map<String, String[]> TAKEOVERS = new ConcurrentHashMap<>();

    /** The shared "nothing of ours on either key" answer, so a null can still mean "never asked". */
    private static final String[] NONE = new String[InputState.STOLEN.length];

    private InputTakeoverSystems() {}

    public static void register(@Nonnull ComponentRegistryProxy<EntityStore> registry) {
        registry.registerSystem(new Keys());
    }

    /**
     * What this item wants installed for the stolen keys, by its own authoring; null in a slot the item
     * does not author with one of our roots.
     */
    @Nonnull
    private static String[] takeover(@Nonnull String itemId)
    {
        String[] cached = TAKEOVERS.get(itemId);
        if (cached != null) return cached;

        Item item = Item.getAssetMap().getAsset(itemId);
        Map<InteractionType, String> authored = item != null ? item.getInteractions() : null;

        String[] wanted = NONE;
        if (authored != null && !authored.isEmpty())
        {
            for (int i = 0; i < InputState.STOLEN.length; i++)
            {
                String root = authored.get(InputState.STOLEN[i]);
                if (root == null || !isFrameworkRoot(root)) continue;

                if (wanted == NONE) wanted = new String[InputState.STOLEN.length];
                wanted[i] = root;
            }
        }

        TAKEOVERS.put(itemId, wanted);
        return wanted;
    }

    /**
     * Whether a root's own interactions (not anything nested) include one this plugin defined. A root
     * that only reaches ours through a fork is somebody else's design.
     */
    private static boolean isFrameworkRoot(@Nonnull String rootId)
    {
        RootInteraction root = RootInteraction.getAssetMap().getAsset(rootId);
        if (root == null) return false;

        String[] ids = root.getInteractionIds();
        if (ids == null) return false;

        for (String id : ids)
        {
            if (id == null) continue;

            Interaction interaction = Interaction.getAssetMap().getAsset(id);
            if (interaction != null && interaction.getClass().getName().startsWith(FRAMEWORK_PACKAGE)) return true;
        }
        return false;
    }

    /** Reconciles the stolen keys to whatever is in the hand, once per player per tick. */
    public static final class Keys extends EntityTickingSystem<EntityStore>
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
            ComponentType<EntityStore, InputState> takeoverType = InputState.getComponentType();
            if (takeoverType == null) return;

            Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);

            ItemStack held = InventoryComponent.getItemInHand(store, ref);
            String itemId = ItemStack.isEmpty(held) ? null : held.getItemId();
            String[] wanted = itemId != null ? takeover(itemId) : NONE;

            InputState record = store.getComponent(ref, takeoverType);
            if (record == null)
            {
                // Nothing installed and nothing wanted: the common case, and it writes nothing.
                if (wanted == NONE) return;

                // PendingAttach, not putComponent: a put would replace state other passes attached this
                // tick; this hands back the one already queued.
                record = PendingAttach.attach(commandBuffer, ref, takeoverType, InputState::new,
                    store.getExternalData().getWorld().getTick());
                if (record == null) return;
            }
            // Nothing of ours held and nothing wanted: the record stays (no churn on swaps) and this is free.
            else if (wanted == NONE && record.noTakeover()) return;

            reconcile(ref, store, commandBuffer, record, wanted);
        }

        /**
         * Points each stolen key at what the held item wants, and takes back only what we gave.
         * Structural changes go through the buffer; value edits are in place, so a no-op tick writes
         * nothing and the network-outdated flag stays meaningful.
         */
        private static void reconcile(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                                      @Nonnull CommandBuffer<EntityStore> commandBuffer,
                                      @Nonnull InputState record, @Nonnull String[] wanted)
        {
            Interactions current = store.getComponent(ref, Interactions.getComponentType());
            if (current == null)
            {
                // The whole component was dropped, so our record describes overrides already gone.
                for (int i = 0; i < InputState.STOLEN.length; i++) record.record(i, null);

                Map<InteractionType, String> fresh = null;
                for (int i = 0; i < InputState.STOLEN.length; i++)
                {
                    if (wanted[i] == null) continue;
                    if (fresh == null) fresh = new EnumMap<>(InteractionType.class);
                    fresh.put(InputState.STOLEN[i], wanted[i]);
                    record.record(i, wanted[i]);
                }

                if (fresh != null) commandBuffer.putComponent(ref, Interactions.getComponentType(), new Interactions(fresh));
                return;
            }

            for (int i = 0; i < InputState.STOLEN.length; i++)
            {
                InteractionType type = InputState.STOLEN[i];
                String want = wanted[i];
                String ours = record.installed(i);
                String have = current.getInteractionId(type);

                if (want == null)
                {
                    // Only ever remove ours.
                    if (ours != null && ours.equals(have)) current.removeInteractionId(type);
                    record.record(i, null);
                    continue;
                }

                // Somebody else's override wins, and we record nothing so we never remove it later.
                if (have != null && ours == null) continue;

                if (!want.equals(have)) current.setInteractionId(type, want);
                record.record(i, want);
            }

            // An emptied override would keep syncing; remove it through the buffer.
            if (current.isEmpty()) commandBuffer.tryRemoveComponent(ref, Interactions.getComponentType());
        }
    }
}
