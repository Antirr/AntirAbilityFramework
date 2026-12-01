package me.antir.abilityframework.builtin.ability3.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.AbilityHolderState;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.LoadoutBar;
import me.antir.abilityframework.builtin.ability3.data.item.AbilityHolderExtension;
import me.antir.abilityframework.builtin.ability3.data.item.AbilityHolderGate;
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Honours the {@link AbilityHolderExtension} on the HELD item: while held, the listed
 * abilities are learned (only the ones the player didn't already know are remembered as
 * granted), a session loadout bar named after the extension's {@code Bar} is added, and the
 * abilities slot into it in list order — so the item's interactions cast fixed slots via
 * {@code CastAbilityAtSlot Bar/Slot}. Switching away removes the bar and unlearns exactly
 * the granted set ({@code AbilityApi.unlearn} fixes every loadout reference).
 *
 * <p>{@code addBar} (not {@code pushBar}) deliberately leaves the ACTIVE bar alone — holding
 * a weapon must not steal focus from the stance/Active bars; the interactions address the bar
 * by name regardless.
 *
 * <p><b>Readout sync.</b> The item's banked values live on the STACK (they belong to the weapon
 * and must survive a chest), but ability JSON reads and writes them as ordinary
 * {@link AbilityData} keys on the caster. This system is the bridge: drawing the item hydrates
 * AbilityData from the stack, and thereafter each side is diffed against the last synced
 * {@linkplain AbilityHolderState#readouts stamp} so whichever moved wins — an ability's
 * {@code CaptureValue} propagates out to the stack, an externally swapped stack propagates in.
 * Sheathing clears the keys so the next weapon starts from its own bank, not the last one's.
 */
public class AbilityHolderSystem extends EntityTickingSystem<EntityStore>
{
    @Nonnull
    private static final Query<EntityStore> QUERY = Query.and(AbilitySlots.getComponentType(), AbilityLoadout.getComponentType());

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return QUERY;
    }

    @Override
    public void tick(float deltaTime, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        for (int i = 0; i < chunk.size(); i++)
        {
            Ref<EntityStore> ref = chunk.getReferenceTo(i);
            if (ref == null || !ref.isValid()) continue;

            ItemStack held = InventoryComponent.getItemInHand(store, ref);
            AbilityHolderExtension holder = held != null ? ItemExtensions.get(held, AbilityHolderExtension.KEYED_CODEC) : null;
            if (holder != null && holder.getAbilities().length == 0 && !holder.hasReadouts()) holder = null;
            // A registered gate can refuse the whole offer ("you have not earned this weapon"). Dropping
            // the holder here — before the item id is taken — is all the re-evaluation this needs: the id
            // falls to "", which reads as a switch-away and revokes, and rises again the moment the gate
            // opens. Asked only when there IS something to give, so ungated items pay nothing.
            if (holder != null && !AbilityHolderGate.none() && !AbilityHolderGate.allowWield(store, ref, held)) holder = null;
            String itemId = holder != null && held.getItem() != null ? held.getItem().getId() : "";

            AbilityHolderState state = store.getComponent(ref, AbilityHolderState.getComponentType());
            if (state == null)
            {
                if (itemId.isEmpty()) continue; // nothing held, nothing to revoke
                state = new AbilityHolderState();
                commandBuffer.addComponent(ref, AbilityHolderState.getComponentType(), state);
            }
            String gateSig = holder != null ? gateSignature(store, ref, holder) : "";
            if (itemId.equals(state.itemId) && gateSig.equals(state.gate))
            {
                // Same item still in hand, same gates: only the banked values can have moved, either side.
                syncReadouts(store, ref, holder, state);
                continue;
            }

            // Mark the transition handled NOW (ticks between queue and execution must not re-queue),
            // then defer the actual learn/unlearn: AbilityApi hits store methods (ensureAndGetComponent)
            // that are illegal while the store is processing systems — commands run FIFO afterwards.
            state.itemId = itemId;
            state.gate = gateSig;
            AbilityHolderExtension toGrant = holder;
            String grantItemId = itemId;
            commandBuffer.run(liveStore ->
            {
                if (!ref.isValid()) return;
                AbilityHolderState liveState = liveStore.getComponent(ref, AbilityHolderState.getComponentType());
                if (liveState == null || !grantItemId.equals(liveState.itemId)) return; // superseded by a later switch
                revoke(liveStore, ref, liveState);
                if (toGrant != null) grant(liveStore, ref, liveState, grantItemId, toGrant);
            });
        }
    }

    /**
     * A compact stamp of which entries the item's own gates are currently locking, diffed against
     * {@link AbilityHolderState#gate} so a gate that opens (or shuts) while the item stays in hand
     * re-runs the grant. "" for the overwhelming majority of items, which author no gates at all —
     * that early return is the whole reason gates live on this extension rather than being asked of
     * some other one per ability per tick.
     */
    @Nonnull
    private static String gateSignature(Store<EntityStore> store, Ref<EntityStore> ref, AbilityHolderExtension holder)
    {
        if (!holder.hasGates()) return "";

        String[] abilities = holder.getAbilities();
        StringBuilder out = new StringBuilder(abilities.length);
        for (String abilityId : abilities)
            out.append(holder.isGatedFor(store, null, ref, abilityId) ? '1' : '0');
        return out.toString();
    }

    // ======================== READOUT SYNC ========================
    /** The wielder's live AbilityData values for {@code holder}'s readouts, in the extension's stamp format. */
    @Nonnull
    private static String dataSignature(@Nullable AbilityData data, AbilityHolderExtension holder)
    {
        StringBuilder out = new StringBuilder(holder.getReadouts().length * 8);
        for (AbilityHolderExtension.Readout readout : holder.getReadouts())
            out.append(data != null ? (long) data.getNumber(readout.keyIndex(), 0.0) : 0L).append(';');
        return out.toString();
    }

    /** Copies every readout's banked value from the stack into the wielder's AbilityData. */
    private static void hydrate(AbilityData data, AbilityHolderExtension holder)
    {
        for (AbilityHolderExtension.Readout readout : holder.getReadouts())
            data.setNumber(readout.keyIndex(), holder.getData(readout.getKey()));
    }

    /**
     * Reconciles the held stack's banked values with the wielder's AbilityData once per tick.
     * Whichever side differs from the last synced stamp is the one that moved; AbilityData wins a
     * genuine tie, since that is where abilities write. A write-back mints a new stack and re-stamps
     * the tooltip — that re-fires InventoryChangeEvent, but {@code ItemDisplaySystem} skips stacks
     * already carrying display metadata, so there is no loop.
     */
    private static void syncReadouts(Store<EntityStore> store, Ref<EntityStore> ref, @Nullable AbilityHolderExtension holder, AbilityHolderState state)
    {
        if (holder == null || !holder.hasReadouts()) return;

        AbilityData data = store.getComponent(ref, AbilityData.getComponentType());
        if (data == null) return; // grant() ensures it; nothing to reconcile until then

        String dataSig = dataSignature(data, holder);
        if (dataSig.equals(state.readouts))
        {
            // AbilityData is where we left it — so any difference is a stack that changed under us.
            String stackSig = holder.signature();
            if (stackSig.equals(state.readouts)) return;
            hydrate(data, holder);
            state.readouts = stackSig;
            return;
        }

        // An ability moved the value: push it out to the stack, which is where it durably lives.
        InventoryComponent.Hotbar hotbar = store.getComponent(ref, InventoryComponent.Hotbar.getComponentType());
        ItemStack held = hotbar != null ? hotbar.getActiveItem() : null;
        if (held == null || ItemStack.isEmpty(held)) return;

        AbilityHolderExtension updated = holder;
        for (AbilityHolderExtension.Readout readout : holder.getReadouts())
            updated = updated.withData(readout.getKey(), (float) data.getNumber(readout.keyIndex(), 0.0));

        ItemStack stamped = ItemExtensions.applyDisplay(ItemExtensions.with(held, AbilityHolderExtension.KEYED_CODEC, updated));
        hotbar.getInventory().setItemStackForSlot(hotbar.getActiveSlot(), stamped, false);
        state.readouts = dataSig;
    }

    /**
     * Removes the session bar, unlearns exactly what the previous item granted, and clears its
     * readout keys — the values are already saved on the stack (the sync writes back on every
     * change), so what is left in AbilityData is stale and must not leak into the next weapon.
     * {@code itemId} stays — the tick owns it.
     */
    private static void revoke(Store<EntityStore> store, Ref<EntityStore> ref, AbilityHolderState state)
    {
        if (!state.bar.isEmpty())
        {
            AbilityLoadout loadout = store.getComponent(ref, AbilityLoadout.getComponentType());
            if (loadout != null) loadout.removeBarByName(state.bar);
        }
        for (String abilityId : state.granted) AbilityApi.unlearn(store, ref, abilityId);
        state.granted.clear();

        if (!state.dataKeys.isEmpty())
        {
            AbilityData data = store.getComponent(ref, AbilityData.getComponentType());
            if (data != null) for (String key : state.dataKeys) data.removeNumber(DataKeys.intern(key));
            state.dataKeys.clear();
        }
        state.bar = "";
        state.readouts = "";
    }

    /**
     * Learns the item's abilities (remembering which were new), adds the bar, slots them in order.
     *
     * <p>An entry the holder's own {@link AbilityHolderExtension.Gate} locks is neither learned nor
     * slotted, but it still CONSUMES its position: the bar keeps its full authored width and every
     * unlocked ability keeps the slot index the item's {@code CastAbilityAtSlot} interactions name.
     * Compacting the list instead would silently rewire a locked slot 0 onto whatever came after it.
     */
    private static void grant(Store<EntityStore> store, Ref<EntityStore> ref, AbilityHolderState state, String itemId,
                              AbilityHolderExtension holder)
    {
        AbilityLoadout loadout = store.getComponent(ref, AbilityLoadout.getComponentType());
        if (loadout == null) return;

        // Draw the weapon's bank into the wielder's data, so ability JSON reads it as a plain key.
        if (holder.hasReadouts())
        {
            AbilityData data = store.ensureAndGetComponent(ref, AbilityData.getComponentType());
            hydrate(data, holder);
            for (AbilityHolderExtension.Readout readout : holder.getReadouts()) state.dataKeys.add(readout.getKey());
            state.readouts = holder.signature();
        }

        String[] abilities = holder.getAbilities();
        String bar = !holder.getBar().isEmpty() ? holder.getBar() : itemId;

        boolean gated = holder.hasGates();
        boolean[] locked = new boolean[abilities.length];
        for (int slot = 0; slot < abilities.length; slot++)
            locked[slot] = gated && holder.isGatedFor(store, null, ref, abilities[slot]);

        for (int slot = 0; slot < abilities.length; slot++)
        {
            if (locked[slot]) continue;
            String abilityId = abilities[slot];
            if (AbilityBooks.knows(store, ref, abilityId)) continue; // already known — never ours to unlearn
            if (AbilityApi.learn(store, ref, abilityId, 1)) state.granted.add(abilityId);
        }

        if (abilities.length == 0) return;

        int barIndex = loadout.barIndexByName(bar);
        if (barIndex < 0) barIndex = loadoutAddBar(loadout, bar, abilities.length);
        if (barIndex >= 0)
        {
            for (int slot = 0; slot < abilities.length; slot++)
            {
                if (locked[slot]) continue; // the slot stays, empty — see the method note
                int bookSlot = AbilityBooks.slotOf(store, ref, abilities[slot]);
                if (bookSlot >= 0 && !loadout.bar(barIndex).contains(bookSlot))
                    loadout.trySlot(store, ref, barIndex, slot, bookSlot);
            }
        }
        state.bar = bar;
    }

    private static int loadoutAddBar(AbilityLoadout loadout, String bar, int capacity)
    {
        return loadout.addBar(new LoadoutBar(bar, Math.max(1, capacity)));
    }
}
