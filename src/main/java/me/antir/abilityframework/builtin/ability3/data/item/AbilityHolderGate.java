package me.antir.abilityframework.builtin.ability3.data.item;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A veto on what a held {@link AbilityHolderExtension} is allowed to hand its wielder — the seam a
 * game layers its own "you have not earned this weapon" rule onto without the framework knowing
 * what earning one means. {@code AbilityHolderSystem} consults every registered gate before it
 * learns anything or adds a bar.
 *
 * <p>Nothing is registered by default, so a game that never registers a gate behaves exactly as
 * before. Gates are consulted on the holder tick, so an implementation must be cheap and must not
 * mutate the store — it is a question, not an action.
 *
 * <p>This is a WHOLESALE veto only: refusing the item entirely (no abilities learned, no loadout bar
 * added — the item still exists and still swings, it just brings nothing with it). Refusing ONE
 * ability is not a gate's job — that lives on the holder itself as
 * {@link AbilityHolderExtension.Gate}, right next to the ability list it guards, so an item with no
 * per-ability requirements is never asked the question at all.
 */
public interface AbilityHolderGate
{
    /** Registered gates, in registration order. Copy-on-write: registration is rare, reads are per-tick. */
    List<AbilityHolderGate> REGISTERED = new CopyOnWriteArrayList<>();

    static void register(@Nonnull AbilityHolderGate gate)
    {
        if (!REGISTERED.contains(gate)) REGISTERED.add(gate);
    }

    /** True when no gate is registered — lets the holder tick skip the question entirely. */
    static boolean none() {
        return REGISTERED.isEmpty();
    }

    /** May {@code entity} take what this held item offers at all? Every gate must agree. */
    static boolean allowWield(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> entity, @Nonnull ItemStack held)
    {
        for (AbilityHolderGate gate : REGISTERED)
        {
            if (!gate.canWield(store, entity, held)) return false;
        }
        return true;
    }

    boolean canWield(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> entity, @Nonnull ItemStack held);
}
