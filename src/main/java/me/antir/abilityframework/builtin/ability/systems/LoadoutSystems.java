package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.HeldBars;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.components.markers.DynamicMarkers;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.runtime.input.InputState;
import me.antir.abilityframework.builtin.ability.components.runtime.input.MovementArbiter;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutBar;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * The upkeep a loadout needs from the tick: handing back a selection that was only ever leased,
 * dropping a build-up whose technique has been put down, and keeping the lit bar on the layer a
 * held kit's keys are currently addressing.
 */
public final class LoadoutSystems
{
    private LoadoutSystems() {}

    /**
     * Drops a charge group's build-up when the cursor leaves the ability that built it; nothing else
     * drops one, since each technique climbs its own ladder ({@link ChargeGroups}). The shared
     * {@code All} ladder belongs to no ability and is never dropped here (it decays or is spent).
     */
    public static final class ChargeFocus extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery()
        {
            return Archetype.of(AbilityLoadoutComponent.getComponentType(),
                AbilityDataComponent.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            AbilityDataComponent data = chunk.getComponent(entityIdx, AbilityDataComponent.getComponentType());
            if (data == null) return;

            // The cursor cannot move within one walk, so resolve it once.
            int held = groupUnder(chunk.getComponent(entityIdx, AbilityLoadoutComponent.getComponentType()));

            AbilityCast cast = null;
            boolean castResolved = false;

            // Backwards: clearing swaps the last entry into the hole.
            for (int i = data.count() - 1; i >= 0; i--)
            {
                int group = ChargeGroups.groupOfKey(data.keyIdAt(i));
                // The shared ladder belongs to nobody, so no cursor can have left it.
                if (group < 0 || group == ChargeGroups.ALL || data.valueAt(i) <= 0.0f) continue;
                if (group == held) continue;

                // Never while a cast of the owning group runs: the cast attach and the cursor move may
                // land on different ticks. The cast is fetched at most once.
                if (!castResolved)
                {
                    cast = commandBuffer.getComponent(chunk.getReferenceTo(entityIdx), AbilityCast.getComponentType());
                    castResolved = true;
                }
                if (cast != null && ChargeGroups.ofAbility(cast.abilityId) == group) continue;

                ChargeGroups.clear(data, group);
            }
        }

        /**
         * The charge group of the ability under the cursor, or -1 when nothing is selected. The cursor
         * follows the ability the mouse buttons are wired to, so selection is exactly "whose chant".
         */
        private static int groupUnder(@Nullable AbilityLoadoutComponent loadout)
        {
            LoadoutBar bar = loadout != null ? loadout.activeBar() : null;
            int slot = bar != null ? bar.highlight() : -1;
            return slot < 0 ? -1 : ChargeGroups.ofAbility(bar.internedSlot(slot));
        }

        /** The interned ability under the cursor, or 0 when nothing is selected. */
        static int abilityUnder(@Nullable AbilityLoadoutComponent loadout)
        {
            LoadoutBar bar = loadout != null ? loadout.activeBar() : null;
            int slot = bar != null ? bar.highlight() : -1;
            return slot < 0 ? 0 : bar.internedSlot(slot);
        }
    }

    /**
     * Drops a {@code "Focus": true} mark when the cursor leaves the technique that placed it (e.g. an
     * armed Maximum), the mark counterpart of {@link ChargeFocus}. Opt-in: most marks belong to their
     * wearer regardless of what is held.
     *
     * <ul>
     * <li>Only self-applied rows: another entity's cursor has nothing to do with the applier's.</li>
     * <li>A row with ability 0 (command, host Java, or restored from disk, since the ability column is
     *     session-only) is never dropped, which also keeps {@code /marker apply} testable.</li>
     * </ul>
     */
    public static final class MarkFocus extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery()
        {
            return Archetype.of(AbilityLoadoutComponent.getComponentType(),
                DynamicMarkers.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            DynamicMarkers marks = chunk.getComponent(entityIdx, DynamicMarkers.getComponentType());
            if (marks == null || marks.count() == 0) return;

            // Link definitions first: an unlinked row reads as unfocused.
            marks.linkIfStale(store.getExternalData().getWorld().getTick(),
                store.getExternalData().getWorld().getTps());

            int held = ChargeFocus.abilityUnder(chunk.getComponent(entityIdx, AbilityLoadoutComponent.getComponentType()));
            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);

            AbilityCast cast = null;
            boolean castResolved = false;

            // Backwards: removeAt swaps the last row into the hole.
            for (int i = marks.count() - 1; i >= 0; i--)
            {
                if (!marks.focusedAt(i)) continue;

                int owner = marks.abilityAt(i);
                // Placed by no ability (see class doc): never dropped.
                if (owner == 0) continue;
                if (owner == held) continue;

                // Somebody else's mark on this entity.
                if (!marks.isSelfMarkAt(i, self)) continue;

                // Never while a cast of the owning ability runs (attach and cursor move may land on
                // different ticks). The cast is fetched at most once.
                if (!castResolved)
                {
                    cast = commandBuffer.getComponent(self, AbilityCast.getComponentType());
                    castResolved = true;
                }
                if (cast != null && cast.abilityId == owner) continue;

                marks.removeAt(i);
            }
        }
    }

    /**
     * Returns a transient bar's cursor once the cast it was leased for is over.
     *
     * <ul>
     * <li>A sweep rather than {@code CastEnded}: presses refused at the gate, finished inline or
     *     interrupted all end differently, and "no cast from that slot" covers every one.</li>
     * <li>Never on the lease tick: the cast attach may not be visible yet.</li>
     * <li>Queries the loadout rather than a lease component, to avoid a structural add per press.</li>
     * </ul>
     */
    public static final class Release extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(AbilityLoadoutComponent.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            AbilityLoadoutComponent loadout = chunk.getComponent(entityIdx, AbilityLoadoutComponent.getComponentType());
            if (loadout == null) return;

            // A deferred unselect (AbilityLoadoutComponent#deferredBar); one int compare when none.
            if (loadout.hasDeferredDeselect())
                applyDeferred(loadout, chunk.getReferenceTo(entityIdx), store, commandBuffer);

            if (!loadout.hasLease()) return;

            if (store.getExternalData().getWorld().getTick() <= loadout.leaseTick()) return;

            Ref<EntityStore> owner = chunk.getReferenceTo(entityIdx);

            // A press still waiting on input arbitration has not happened yet; the lease must outlive
            // the settle or the tile stops flashing before the ability fires.
            ComponentType<EntityStore, MovementArbiter> arbiterType = MovementArbiter.getComponentType();
            MovementArbiter arbiter = arbiterType != null ? commandBuffer.getComponent(owner, arbiterType) : null;
            if (arbiter != null && arbiter.hasPress() && arbiter.slot() == loadout.leaseSlot()) return;

            // A cast from the leased slot (including a later repeat) is the lease still in use.
            AbilityCast cast = commandBuffer.getComponent(owner, AbilityCast.getComponentType());
            if (cast != null && cast.slot == loadout.leaseSlot()) return;

            loadout.releaseLease();
        }

        /**
         * Applies a waiting unselect once the gesture repeat window ran out without a second tap. The
         * guards of {@code CastAbilityInteraction.finishShortPress} are re-asked: the cursor may have
         * moved, or the slot may have started a hold.
         */
        private static void applyDeferred(AbilityLoadoutComponent loadout, Ref<EntityStore> owner,
                                          Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer)
        {
            if (store.getExternalData().getWorld().getTick() < loadout.deferredDeselectTick()) return;

            String barName = loadout.deferredDeselectBar();
            int slot = loadout.deferredDeselectSlot();
            loadout.cancelDeferredDeselect();

            if (loadout.selectedSlot(barName) != slot) return;
            if (AbilitySystems.holding(commandBuffer, owner, slot, barName)) return;
            loadout.deselect(barName);
        }
    }

    /**
     * Keeps the lit bar on the layer a layered kit's keys are addressing. Slot keys resolve their bar
     * from focus history without claiming focus, so without this the mouse buttons and HUD stay on the
     * unaddressed layer.
     *
     * <ul>
     * <li>The item's {@code SetLoadout} {@code Chord} declares both layers; read through
     *     {@link HeldBars}, which the HUD also asks, so focus and the lit panel cannot disagree.</li>
     * <li>Derived every tick from (held item, modifier held), never remembered: a missed release heals
     *     next tick. A tick that changes nothing writes nothing.</li>
     * <li>Only items that author a {@code Chord}.</li>
     * </ul>
     */
    public static final class LayerFocus extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery()
        {
            return Archetype.of(AbilityLoadoutComponent.getComponentType(), PlayerRef.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            AbilityLoadoutComponent loadout = chunk.getComponent(entityIdx, AbilityLoadoutComponent.getComponentType());
            if (loadout == null) return;

            Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);
            ItemStack held = InventoryComponent.getItemInHand(store, ref);
            if (ItemStack.isEmpty(held)) return;

            // Only a layered kit; a one-layer item's focus is a write and must not be reclaimed here.
            HeldBars.Kit kit = HeldBars.of(held.getItemId());
            if (!kit.layered()) return;

            boolean chorded = HeldBars.chorded(kit, commandBuffer, ref,
                store.getExternalData().getWorld().getTick());

            // Already on this layer, including a set member the owner cycled to.
            if (kit.onLayer(loadout.activeBarName(), chorded)) return;

            String[] set = kit.setOn(chorded);
            loadout.restoreFocus(set.length > 0 ? set : null, kit.barOn(chorded));
        }
    }
}
