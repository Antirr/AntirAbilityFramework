package me.antir.abilityframework.builtin.stance.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.RefChangeSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.protocol.EquipmentUpdate;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.InventorySystems;
import com.hypixel.hytale.server.core.inventory.InventoryUtils;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.player.PlayerSettings;
import com.hypixel.hytale.server.core.modules.entity.tracker.EntityTrackerSystems;
import com.hypixel.hytale.server.core.modules.interaction.Interactions;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.stance.component.InteractionStance;
import me.antir.abilityframework.builtin.stance.StanceFocus;
import me.antir.abilityframework.builtin.stance.StanceModule;
import me.antir.abilityframework.builtin.stance.data.StanceRegistry;
import me.antir.abilityframework.builtin.stance.data.Stance;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/**
 * The systems that render {@link InteractionStance}: one for what an entity's keys do, one for what
 * everyone else sees them holding, and one that unwinds both when the component goes away.
 *
 * <p>There is exactly ONE writer of the engine's {@code Interactions} component here, and that is
 * the point of the package. That component is shared ground: it is consulted before the held item
 * for every input, and two systems reconciling the same key have no winner. The symptom when they
 * fight is a key that silently does nothing, which is indistinguishable from an unmet requirement or
 * a broken bind, and it cost a real debugging session before this existed.
 */
public final class StanceSystems
{
    private StanceSystems() {}

    /**
     * Keeps an entity's engine-level {@code Interactions} overrides and loadout focus in step with
     * the stance it is in and the item in its hand.
     *
     * <h2>A stamp, then a heartbeat</h2>
     * The override map depends on exactly two things: which stance is in force, and what is held. A
     * hash of the pair is compared first, and on the overwhelming majority of ticks that is the whole
     * of the work: one int compare and one increment. Everything below it runs on a change, or once
     * every {@link #REASSERT_TICKS} ticks.
     *
     * <p>The heartbeat is not paranoia, it earns its keep three ways:
     *
     * <ul>
     *   <li><b>The bar may not exist yet.</b> A stance can be entered before the content that grants
     *       its bars has run, and {@link #enterBar} simply declines until they are installed. The
     *       stamp does not change while it waits, so without a heartbeat the stance would never park
     *       and the entity would sit on somebody else's bar forever.</li>
     *   <li><b>There is no "held item changed" event to subscribe to.</b> Equipment sync is edge
     *       driven off container flags no other system can read, and a container can mark itself
     *       outdated without the visible hand changing. The stamp catches every change that matters
     *       on the tick it happens; the heartbeat covers the ones it cannot see.</li>
     *   <li><b>The client can miss an install.</b> An override the server believes it wrote but the
     *       client never received is a player pressing dead keys with nothing in any log. Re-asserting
     *       is a cheap self-heal for a fault that is otherwise invisible.</li>
     * </ul>
     *
     * <p>Note this is the reconcile CADENCE, not a write cadence. {@link #applyOverrides} compares
     * per key and writes only differences, so a heartbeat that finds the map already correct writes
     * nothing and leaves the component's network-outdated flag alone.
     */
    public static final class Reconcile extends EntityTickingSystem<EntityStore>
    {
        /**
         * Full-reconcile cadence in ticks. Far slower than the visual system's, deliberately: the
         * stamp already catches every change on the tick it happens, so this only has to bound how
         * long a retry or a desync can go unnoticed.
         */
        private static final int REASSERT_TICKS = 20;

        /** Built on first ask, once the component type exists. Null until then; see getQuery. */
        private Query<EntityStore> query;

        @Nonnull
        @Override
        public Query<EntityStore> getQuery()
        {
            if (this.query == null)
            {
                // Not cached when the type is absent. getQuery may be asked before the component is
                // registered, and an empty archetype remembered from that moment would switch the
                // system off for the life of the server with nothing to show for it.
                ComponentType<EntityStore, InteractionStance> type = InteractionStance.getComponentType();
                if (type == null) return Archetype.empty();
                this.query = Archetype.of(type);
            }
            return this.query;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            ComponentType<EntityStore, InteractionStance> type = InteractionStance.getComponentType();
            if (type == null) return;

            InteractionStance state = chunk.getComponent(entityIdx, type);
            if (state == null) return;

            Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);
            ItemStack stack = InventoryComponent.getItemInHand(store, ref);
            Item held = ItemStack.isEmpty(stack) ? null : stack.getItem();
            String heldId = ItemStack.isEmpty(stack) ? null : stack.getItemId();

            boolean switching = !state.applied.equals(state.stance());
            // The overlay joins the stamp rather than forcing a pass of its own: pushing and dropping
            // one are both changes to what the keys should be, and the stamp is exactly the question
            // "has that changed". A pushed overlay therefore lands on the NEXT tick, same as a stance.
            int stamp = 31 * (31 * state.stance().hashCode() + state.overlay().hashCode())
                + (heldId != null ? heldId.hashCode() : 0);
            if (!switching && stamp == state.stamp && ++state.ticksSinceAssert < REASSERT_TICKS) return;

            state.stamp = stamp;
            state.ticksSinceAssert = 0;

            StanceFocus focus = StanceModule.focus();

            // LEAVING comes first and is the old stance's business, not the new one's: the bar it
            // displaced has to go back before the arriving stance is allowed to record what IT
            // displaced, or the second entry would remember the first stance's bar as the player's.
            if (switching)
            {
                Stance previous = StanceRegistry.of(state.applied);
                if (previous != null) leaveBar(state, previous, focus, store, ref);
                state.applied = state.stance();
            }

            Stance stance = state.resolved();
            applyOverrides(ref, store, commandBuffer, desired(stance, state.resolvedOverlay(), held));

            // An item that focuses a bar of its own drives focus, and a stance must not fight it. The
            // question is asked of the ITEM's SwapTo binding rather than of a list of kit item ids,
            // so no project has to hand the framework one.
            if (stance != null && stance.movesFocus() && !Stance.itemDrivesLoadout(held))
                enterBar(state, stance, focus, store, ref);
        }

        /**
         * The override table these stances want right now, empty for "own no input".
         *
         * <p>The overlay is written SECOND and therefore wins every key it names, which is the whole
         * of its precedence rule — it is laid over the base, not merged with it. A key the overlay
         * leaves alone still answers to the base stance, so a channel that wants one button does not
         * have to restate the other twenty.
         *
         * <p>Each is asked its own {@code rootFor}, so the yield rule stays per stance: an overlay
         * that must claim its key whatever is in hand writes {@code "Yield": "Never"} and gets it,
         * without changing what the base stance does about the hand.
         */
        @Nonnull
        private static Map<InteractionType, String> desired(@Nullable Stance stance, @Nullable Stance overlay,
                                                            @Nullable Item held)
        {
            Map<InteractionType, String> map = new EnumMap<>(InteractionType.class);
            claim(map, stance, held);
            claim(map, overlay, held);
            return map;
        }

        /** Writes one stance's claims into {@code map}, replacing whatever was already on those keys. */
        private static void claim(@Nonnull Map<InteractionType, String> map, @Nullable Stance stance,
                                  @Nullable Item held)
        {
            if (stance == null) return;

            int claimed = stance.claimedMask();
            for (InteractionType type : InteractionType.VALUES)
            {
                if ((claimed & (1 << type.ordinal())) == 0) continue;

                String root = stance.rootFor(type, held);
                if (root != null) map.put(type, root);
            }
        }

        /**
         * Reconciles the entity's {@code Interactions} component to {@code desired}.
         *
         * <p>Structural work goes through the command buffer; value edits are done in place, which is
         * safe from a ticking system and is what keeps the component's network-outdated flag
         * meaningful, since a no-change tick then writes nothing.
         *
         * <p>Only keys some stance CLAIMS are considered, and a key is only ever cleared when what is
         * on it is a root some stance DECLARES. Both sets come from the loaded assets rather than from
         * a hardcoded list, so an override another system put on this entity outlives us by
         * construction, and a row left behind by a stance that has since been edited away is still
         * recognised and cleared.
         */
        private static void applyOverrides(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                                           @Nonnull CommandBuffer<EntityStore> commandBuffer,
                                           @Nonnull Map<InteractionType, String> desired)
        {
            Interactions current = store.getComponent(ref, Interactions.getComponentType());
            if (current == null)
            {
                if (!desired.isEmpty())
                    commandBuffer.addComponent(ref, Interactions.getComponentType(), new Interactions(desired));
                return;
            }

            int claimed = StanceRegistry.claimedMask();
            for (InteractionType type : InteractionType.VALUES)
            {
                if ((claimed & (1 << type.ordinal())) == 0) continue;

                String want = desired.get(type);
                String have = current.getInteractionId(type);
                if (want != null)
                {
                    if (!want.equals(have)) current.setInteractionId(type, want);
                }
                else if (StanceRegistry.owns(have)) current.removeInteractionId(type);
            }

            // An empty component would keep syncing for nothing.
            if (current.isEmpty()) commandBuffer.tryRemoveComponent(ref, Interactions.getComponentType());
        }

        /**
         * Parks focus on the first of the stance's bars this entity actually has, remembering where
         * it came from. A no-op once already on one of them, and a no-op that leaves the record alone
         * while none of them is installed, so the heartbeat simply tries again.
         */
        private static void enterBar(@Nonnull InteractionStance state, @Nonnull Stance stance,
                                     @Nonnull StanceFocus focus, @Nonnull Store<EntityStore> store,
                                     @Nonnull Ref<EntityStore> ref)
        {
            String active = focus.activeBar(store, ref);
            if (stance.isOwnBar(active)) return;

            String target = focus.firstHeld(store, ref, stance.bars());
            if (target == null) return;

            state.setPreviousBar(active != null ? active : "");
            focus.focus(store, ref, target, stance.deselect());
        }

        /**
         * Undoes {@link #enterBar}, but only while focus is still on one of the stance's own bars, so
         * a deliberate move elsewhere since is not silently reverted. The record is cleared either
         * way: a stance that has been left owes the next entry nothing, and a stale name would restore
         * a bar the owner has since navigated away from.
         *
         * <p>Deliberately does NOT clear the restored bar's selection. A selection is per bar and is
         * the cursor the slotless buttons address, so dropping it would cost the owner their chosen
         * ability for the sole reason that they used a stance.
         */
        private static void leaveBar(@Nonnull InteractionStance state, @Nonnull Stance stance,
                                     @Nonnull StanceFocus focus, @Nonnull Store<EntityStore> store,
                                     @Nonnull Ref<EntityStore> ref)
        {
            String previous = state.previousBar();
            state.setPreviousBar("");

            if (previous.isEmpty() || stance.isOwnBar(previous)) return;
            if (!stance.isOwnBar(focus.activeBar(store, ref))) return;
            if (focus.firstHeld(store, ref, new String[] { previous }) == null) return;

            focus.focus(store, ref, previous, false);
        }
    }

    /**
     * Gives a stance its own idle without putting anything in the entity's hand.
     *
     * <p>The client derives a player's entire locomotion animation set from ONE string: the
     * {@code rightHandItemId} of the {@code EquipmentUpdate} component update.
     * {@code InventoryUtils.createEquipmentUpdate} fills it with the held item's id, or the literal
     * {@code "Empty"} for a bare hand, and nothing else on the server can override an entity's
     * animation set. {@code ActiveAnimationComponent} and {@code PlayAnimation(AnimationSlot.Movement)}
     * are the builder-tools FREEZE, which pins one clip and would kill walking, not a set swap.
     *
     * <p>So this re-queues the same update with {@code rightHandItemId} pointed at the stance's
     * carrier. The inventory is never touched: the entity really is unarmed, with nothing to drop or
     * swap away, and swapping to a real item hands the animation set straight back to that item
     * because the spoof only ever applies to a genuinely empty hand.
     *
     * <p>Runs in {@code QUEUE_UPDATE_GROUP} strictly AFTER {@link InventorySystems.SyncEquipmentSystem},
     * so a genuine equipment sync in the same tick is overwritten rather than overwriting us.
     */
    public static final class Visual extends EntityTickingSystem<EntityStore>
    {
        /** Re-assert cadence in ticks: the ceiling on how long a broadcast can hold the wrong set. */
        private static final int REASSERT_TICKS = 5;

        /** Built on first ask, once the component type exists. Null until then; see getQuery. */
        private Query<EntityStore> query;

        private Set<Dependency<EntityStore>> dependencies;

        @Nonnull
        @Override
        public Query<EntityStore> getQuery()
        {
            if (this.query == null)
            {
                // See Reconcile.getQuery: an empty archetype is never cached.
                ComponentType<EntityStore, InteractionStance> type = InteractionStance.getComponentType();
                if (type == null) return Archetype.empty();
                this.query = Query.and(EntityTrackerSystems.Visible.getComponentType(), type);
            }
            return this.query;
        }

        @Override
        public SystemGroup<EntityStore> getGroup() {
            return EntityTrackerSystems.QUEUE_UPDATE_GROUP;
        }

        @Override
        public Set<Dependency<EntityStore>> getDependencies()
        {
            if (this.dependencies == null)
            {
                // Strictly after the real sync: whoever queues last is what the client sees.
                dependencies = Set.of(new SystemDependency<>(Order.AFTER, InventorySystems.SyncEquipmentSystem.class));
            }
            return this.dependencies;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            ComponentType<EntityStore, InteractionStance> type = InteractionStance.getComponentType();
            if (type == null) return;

            EntityTrackerSystems.Visible visible =
                chunk.getComponent(entityIdx, EntityTrackerSystems.Visible.getComponentType());
            InteractionStance state = chunk.getComponent(entityIdx, type);
            if (visible == null || state == null) return;

            Stance stance = state.resolved();
            Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);

            // Only a genuinely bare hand gets the carrier: with any item held the client already has
            // an animation set from it, and overriding that would be a lie about what is wielded.
            // This is also what makes hotbar swapping behave, and both directions are caught by the
            // fingerprint rather than needing an event.
            boolean bare = ItemStack.isEmpty(InventoryComponent.getItemInHand(store, ref));
            String carrier = null;
            if (bare && stance != null && stance.dresses())
            {
                carrier = stance.carrierFor(StanceModule.focus().activeBar(store, ref));
            }

            EquipmentUpdate real = realEquipment(store, ref);
            int fingerprint = fingerprint(real, store, ref, carrier);

            boolean changed = state.visualFingerprint != fingerprint;
            boolean newViewers = !visible.newlyVisibleTo.isEmpty();
            // Only a spoofing entity needs the heartbeat: with nothing overridden, whatever the
            // engine last broadcast is already correct.
            boolean reassert = carrier != null && ++state.visualTicksSincePush >= REASSERT_TICKS;
            // The one push nothing else would make: the carrier has just gone away (a stance change,
            // or a stance that dressed the hand being left), and the truth has to go back out because
            // the engine only broadcasts equipment on a real inventory change.
            boolean undress = carrier == null && state.spoofing;
            if (!changed && !newViewers && !reassert && !undress) return;

            state.visualFingerprint = fingerprint;
            state.visualTicksSincePush = 0;
            state.spoofing = carrier != null;
            if (carrier != null) real.rightHandItemId = carrier;

            // A content change, the heartbeat or an undress goes to EVERYONE; otherwise only a newly
            // visible viewer, who has just received the engine's version, needs catching up.
            var targets = (changed || reassert || undress) ? visible.visibleTo : visible.newlyVisibleTo;
            for (EntityTrackerSystems.EntityViewer viewer : targets.values())
                viewer.queueUpdate(ref, real);
        }

        /**
         * Everything that should force a re-push. The equipment payload covers armour and both hands;
         * the active-slot state is folded in on top because {@code getItemInHand} resolves through it
         * (tools container when engaged, hotbar otherwise) and a swap between two EMPTY slots leaves
         * the payload identical while still triggering the engine to broadcast. The carrier closes the
         * loop on a bar change inside one stance, which changes nothing else the client can see.
         */
        private static int fingerprint(@Nonnull EquipmentUpdate update, @Nonnull Store<EntityStore> store,
                                       @Nonnull Ref<EntityStore> ref, @Nullable String carrier)
        {
            int hash = update.rightHandItemId != null ? update.rightHandItemId.hashCode() : 0;
            hash = hash * 31 + (update.leftHandItemId != null ? update.leftHandItemId.hashCode() : 0);
            hash = hash * 31 + Arrays.hashCode(update.armorIds);
            hash = hash * 31 + (carrier != null ? carrier.hashCode() : 0);

            InventoryComponent.Hotbar hotbar = store.getComponent(ref, InventoryComponent.Hotbar.getComponentType());
            hash = hash * 31 + (hotbar != null ? hotbar.getActiveSlot() : -1);

            InventoryComponent.Tool tool = store.getComponent(ref, InventoryComponent.Tool.getComponentType());
            hash = hash * 31 + (tool != null ? tool.getActiveSlot() : -1);
            return hash * 31 + (tool != null && tool.isUsingToolsItem() ? 1 : 0);
        }
    }

    /**
     * THE HOTBAR IS NEVER SPOOFED, and the attempt is not coming back without a different mechanism.
     *
     * <p>A {@code Hand} system used to re-send the wearer's own hotbar section with the carrier
     * dropped into the active slot, so that the client — which looks a reticle up through the HELD
     * ITEM'S definition — would draw the block crosshair for a stance that is genuinely unarmed.
     *
     * <p>It cannot be had that way. The hotbar slot is the same fact as the hand, so the carrier
     * became a phantom item sitting in the bar: no icon, not movable, following the active slot
     * around, and the client resolving its predicted interactions through an item the server does
     * not believe is held. That is a stance that blocks the very inputs it exists to install, in
     * exchange for a crosshair.
     *
     * <p>{@link Visual} is the whole of the visual story: {@code rightHandItemId} on the equipment
     * update, which every client (the wearer's own included) uses to pick an animation set, and
     * which nothing derives an inventory slot from. A reticle for an unarmed stance needs a channel
     * that is not the inventory; there is no such channel today.
     */

    /**
     * Unwinds a stance when the component itself is removed, which is what makes "this entity has no
     * stances any more" mean nothing more than taking the component off.
     *
     * <p>The engine fires this hook only on an explicit component removal, because
     * {@code Store.removeEntity} does not walk components. A logout therefore leaves the persisted
     * stance intact rather than tearing it down on the way out, which is the intent: a stance is a
     * posture somebody chose, not a session artefact.
     */
    public static final class Detach extends RefChangeSystem<EntityStore, InteractionStance>
    {
        /** Built on first ask, once the component type exists. Null until then; see getQuery. */
        private Query<EntityStore> query;

        @Nonnull
        @Override
        public ComponentType<EntityStore, InteractionStance> componentType() {
            return InteractionStance.getComponentType();
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery()
        {
            if (this.query == null)
            {
                // Not cached when the type is absent. getQuery may be asked before the component is
                // registered, and an empty archetype remembered from that moment would switch the
                // system off for the life of the server with nothing to show for it.
                ComponentType<EntityStore, InteractionStance> type = InteractionStance.getComponentType();
                if (type == null) return Archetype.empty();
                this.query = Archetype.of(type);
            }
            return this.query;
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of();
        }

        @Override
        public void onComponentRemoved(@Nonnull Ref<EntityStore> ref, @Nonnull InteractionStance state,
                                       @Nonnull Store<EntityStore> store,
                                       @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Stance stance = state.resolved();

            if (stance != null) Reconcile.leaveBar(state, stance, StanceModule.focus(), store, ref);

            // With the component gone the entity leaves the reconcile's query, so nothing would ever
            // look at its override rows again. They come off here, through the same two derived sets
            // the reconcile clears by, and for the same reason: a row we did not write is not ours.
            clearOverrides(ref, store, commandBuffer);

            // Equipment last, because it is the only piece a viewer can see.
            if (state.spoofing) restoreEquipment(store, ref);
        }

        private static void clearOverrides(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                                           @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Interactions current = store.getComponent(ref, Interactions.getComponentType());
            if (current == null) return;

            int claimed = StanceRegistry.claimedMask();
            for (InteractionType type : InteractionType.VALUES)
            {
                if ((claimed & (1 << type.ordinal())) == 0) continue;
                if (StanceRegistry.owns(current.getInteractionId(type))) current.removeInteractionId(type);
            }

            if (current.isEmpty()) commandBuffer.tryRemoveComponent(ref, Interactions.getComponentType());
        }

        // Entering needs no hook: the reconcile picks a stance up from the component's own state, and
        // the bar in particular has to keep retrying until the bars it wants are actually installed.
        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull InteractionStance state,
                                     @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}

        @Override
        public void onComponentSet(@Nonnull Ref<EntityStore> ref, @Nullable InteractionStance previous,
                                   @Nonnull InteractionStance state, @Nonnull Store<EntityStore> store,
                                   @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}
    }

    // ======================== EQUIPMENT ========================
    /** The equipment update the engine itself would have sent for this entity right now. */
    @Nonnull
    public static EquipmentUpdate realEquipment(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref)
    {
        EquipmentUpdate update = InventoryUtils.createEquipmentUpdate(ref, store,
            store.getComponent(ref, PlayerSettings.getComponentType()),
            store.getComponent(ref, InventoryComponent.Armor.getComponentType()),
            store.getComponent(ref, InventoryComponent.Utility.getComponentType()));
        if (update.rightHandItemId == null) update.rightHandItemId = Stance.UNARMED_DEFAULTS;
        return update;
    }

    /**
     * Tells every viewer the truth about what this entity is holding. Needed when a spoof ends,
     * because nothing else would: the engine only broadcasts equipment on a real inventory change, so
     * without this the stance animations linger until the next item swap.
     */
    public static void restoreEquipment(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref)
    {
        EntityTrackerSystems.Visible visible =
            store.getComponent(ref, EntityTrackerSystems.Visible.getComponentType());
        if (visible == null) return;

        EquipmentUpdate real = realEquipment(store, ref);
        for (EntityTrackerSystems.EntityViewer viewer : visible.visibleTo.values())
            viewer.queueUpdate(ref, real);
    }

}
