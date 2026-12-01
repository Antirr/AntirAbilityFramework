package me.antir.abilityframework.builtin.ability3.core.slots;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.core.TriggerDispatch;
import me.antir.abilityframework.builtin.ability3.core.triggers.TriggerFamily;

import javax.annotation.Nonnull;

/**
 * Keeps a player's <i>active</i> loadout bar aligned to the slot item they are holding: each held item
 * selects the {@link SlotGroup group} that {@link SlotLayoutRegistry#groupForItem lists} it, landing on the
 * group's first bar (or, for a {@link SlotGroup#rememberLast remember-last} group, the bar of it last
 * active) and applying the group's landing highlight. This is what lets each item's Ability1/2/3/Use read
 * the right abilities and the physical Primary/Secondary drive the highlighted ability's moves.
 *
 * <p>The concrete groups are content-registered against {@link SlotLayoutRegistry}; this system carries no
 * bar names or item ids of its own (with nothing registered it no-ops). Polls the held item each tick (a
 * component read + an id compare) and acts only when the group changes — recorded in {@link SlotHeldState},
 * granted lazily on first sight. Component-value mutations (setActiveBar) are safe from a ticking system;
 * the structural {@link SlotHeldState} grant uses the forked command buffer.
 */
public final class SlotHeldSystem extends EntityTickingSystem<EntityStore>
{
    @Nonnull
    private static final Query<EntityStore> QUERY;

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return QUERY;
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        AbilityLoadout loadout = chunk.getComponent(entityIdx, AbilityLoadout.getComponentType());
        if (loadout == null) return;
        Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);

        ItemStack held = InventoryComponent.getItemInHand(store, ref);
        String group = SlotLayoutRegistry.groupForItem(held);

        SlotHeldState state = store.getComponent(ref, SlotHeldState.getComponentType());
        if (state == null)
        {
            // First sight — attach and pick up the work next tick (once the buffer flushes).
            commandBuffer.addComponent(ref, SlotHeldState.getComponentType(), new SlotHeldState());
            return;
        }

        // OnDeselect/OnSelect edge: whenever the active bar's SELECTED ability changes (slot
        // tap/hold, SelectAbility action, bar switch, command, relog restoring a persisted
        // highlight), fire the losing then the gaining ability's selection triggers — each
        // slot-scoped like OnLevelUp, so no other ability reacts. One watcher covers every
        // highlight write site; a bar sync below lands here next tick.
        int selected = loadout.selectedBookSlot();
        int previous = state.lastSelectedBookSlot();
        if (selected != previous)
        {
            state.setLastSelectedBookSlot(selected);
            if (previous >= 0) // EMPTY and SELECTION_UNKNOWN both mean "nothing to tear down"
                TriggerDispatch.dispatch(store, commandBuffer, ref, TriggerFamily.ON_DESELECT,
                    null, null, null, previous);
            // The highlight is allowed to LAND on a locked slot — that's what stops a lock from
            // stranding the cursor on the slot before it — but landing there must not arm
            // anything, so the OnSelect door never opens. OnDeselect above still fired, so the
            // ability we left correctly tears down and its Scope:Selected passives stop.
            String selectedId = selected >= 0 ? AbilityBooks.abilityId(store, ref, selected) : null;
            if (selected >= 0 && !AbilityBooks.isLocked(store, ref, selectedId,
                    AbilityBooks.program(store, ref, selected, AbilityDefinitions.generation())))
                TriggerDispatch.dispatch(store, commandBuffer, ref, TriggerFamily.ON_SELECT,
                    null, null, null, selected);
        }

        // OnUnslotted edge: an ability that has LEFT every bar. Distinct from the deselect above —
        // that one is about the highlight and leaves the ability slotted and upkept — and it is the
        // only place the exit can be seen at all, because a Slotted-scoped door's own ticks are
        // exactly what stopped. Priming (slottedKnown) is what stops a relog reading as "everything
        // was just unslotted" and tearing down every stance the player legitimately had running.
        long slotted = 0L;
        int watched = Math.min(AbilityBooks.slotCount(store, ref), Long.SIZE);
        for (int bookSlot = 0; bookSlot < watched; bookSlot++)
            if (loadout.isSlotted(bookSlot)) slotted |= 1L << bookSlot;
        if (slotted != state.lastSlottedMask())
        {
            long dropped = state.slottedKnown() ? state.lastSlottedMask() & ~slotted : 0L;
            state.setLastSlottedMask(slotted);
            while (dropped != 0L)
            {
                int bookSlot = Long.numberOfTrailingZeros(dropped);
                dropped &= dropped - 1;
                TriggerDispatch.dispatch(store, commandBuffer, ref, TriggerFamily.ON_UNSLOTTED,
                    null, null, null, bookSlot);
            }
        }

        // Not holding a slot item: leave the loadout alone, but forget the group so re-holding re-syncs.
        if (group == null)
        {
            state.setLastGroup("");
            return;
        }
        if (group.equals(state.lastGroup())) return; // no change — the common case

        SlotLayoutRegistry.install(loadout);
        loadout.migrateLegacy(store, ref);

        SlotGroup g = SlotLayoutRegistry.group(group);
        int current = loadout.activeBarIndex();
        int target;
        if (g != null && g.rememberLast())
        {
            // Restore the remembered bar of this group (or land on the first) unless we're already on one.
            target = SlotLayoutRegistry.isInGroup(loadout, current, group) ? current : state.lastRememberedBar();
            if (target < 0 || !SlotLayoutRegistry.isInGroup(loadout, target, group))
                target = SlotLayoutRegistry.firstBarOfGroup(loadout, group);
        }
        else
        {
            // Leaving a remember-last group: remember which of its bars we were on so it restores later.
            SlotGroup cur = SlotLayoutRegistry.group(SlotLayoutRegistry.groupOfBar(loadout.bar(current).name()));
            if (cur != null && cur.rememberLast()) state.setLastRememberedBar(current);
            target = SlotLayoutRegistry.firstBarOfGroup(loadout, group);
        }

        if (target >= 0)
        {
            loadout.setActiveBar(target);
            // Apply the group's landing highlight: a fixed-selection bar (e.g. Combat) lands pre-selected so
            // Primary/Secondary drive its moves; a free-form bar (landingSlot < 0) starts unselected.
            int landing = g != null ? g.landingSlot() : -1;
            if (landing >= 0) loadout.setHighlight(landing);
            else loadout.clearHighlight(); // a freshly-entered loadout starts unselected — tap a slot to arm it
            PlayerRef player = chunk.getComponent(entityIdx, PlayerRef.getComponentType());
            if (player != null && (g == null || !g.isQuiet()))
                player.sendMessage(Message.raw("Loadout: " + SlotLayoutRegistry.describe(loadout, store, ref, loadout.bar(target).name())));
        }
        state.setLastGroup(group);
    }

    static
    {
        QUERY = Query.and(AbilityLoadout.getComponentType(), PlayerRef.getComponentType());
    }
}
