package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.scratch.ItemAugmentState;
import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.ability.data.item.AbilityAugmentExtension;
import me.antir.abilityframework.builtin.ability.data.item.AbilityGrantExtension;
import me.antir.abilityframework.builtin.ability.data.item.ItemAbilities;
import me.antir.abilityframework.builtin.ability.data.item.ItemPlaces;
import me.antir.abilityframework.builtin.ability.data.item.ItemAbilityExtension;
import me.antir.abilityframework.builtin.ability.data.item.ItemAugments;
import me.antir.abilityframework.builtin.ability.data.item.WornItems;
import me.antir.abilityframework.builtin.ability.data.mod.ModGrant;
import me.antir.abilityframework.builtin.ability7.api.Ability7Api;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps an entity's item-borne ability mods and granted abilities in step with what it is holding,
 * wearing and carrying. Items are standing facts, so grants are recomputed from current state rather
 * than driven by events (the {@code Augment} verb is for events). See {@link AbilityAugmentExtension}
 * and {@link WornItems}.
 *
 * <p>Idle cost is a reference compare per slot against {@link ItemAugmentState}; nothing is decoded
 * until a slot's stack object changes.
 */
public final class ItemAugmentSystems
{
    private ItemAugmentSystems() {}

    /** Prefix on every {@code ModGrant}/ability source this layer places, visible in {@code /ability mods}. */
    public static final String SOURCE_PREFIX = "item:";

    /** Prefix for stowed slots, which are numbered independently of the held/worn walk. */
    public static final String STOWED_SOURCE_PREFIX = "item:stowed:";

    /** Installs the sweep. Must run after the module has registered its components. */
    public static void register(ComponentRegistryProxy<EntityStore> entityRegistry) {
        entityRegistry.registerSystem(new Sweep());
    }

    /**
     * Re-derives the item layer's grants whenever the entity's hand or equipment moved. Queried on
     * having containers, not on being a player, so NPCs wearing gear work the same.
     */
    public static final class Sweep extends EntityTickingSystem<EntityStore>
    {
        private static final Query<EntityStore> QUERY = Query.or(
            InventoryComponent.Hotbar.getComponentType(),
            InventoryComponent.Armor.getComponentType());

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Override
        public void tick(float deltaTime, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            if (ref == null || !ref.isValid()) return;

            // Attached for everything the query reaches: the remembered stacks make the idle pass cheap.
            ItemAugmentState state = store.getComponent(ref, ItemAugmentState.getComponentType());
            if (state == null)
            {
                state = new ItemAugmentState();
                commandBuffer.addComponent(ref, ItemAugmentState.getComponentType(), state);
            }

            state.beginScan();
            ItemPlaces.forEach(store, ref, state);
            boolean moved = state.endScan();

            // Stowed containers are not polled: only one that reported a change is walked, and only when
            // some item declares a placement reaching a stowed slot.
            if (ItemPlaces.scansStowed())
            {
                state.ensureListening(store, ref);
                moved |= state.consumeStowedChanged() && state.scanStowed(store, ref) && stowedGrants(state);
            }

            if (!moved) return;

            World world = store.getExternalData().getWorld();
            regrant(commandBuffer, ref, state, world.getTick(), Math.max(1, world.getTps()));
        }

        /** Whether anything now stowed declares a placement that counts there. */
        private static boolean stowedGrants(ItemAugmentState state)
        {
            for (int slot = 0; slot < state.stowedCount(); slot++)
            {
                ItemStack stack = state.stowedStackAt(slot);
                if (stack == null) continue;

                String place = state.stowedPlaceAt(slot);
                ItemAbilityExtension inline = ItemAbilities.inlineOf(stack);
                if (inline != null && inline.appliesIn(place, ItemPlaces.Kind.STOWED)) return true;

                AbilityGrantExtension grants = ItemAbilities.grantsOf(stack);
                if (grants != null && grants.appliesIn(place, ItemPlaces.Kind.STOWED)) return true;
            }
            return false;
        }

        /**
         * Lifts every grant the item layer holds and places the ones the current slots call for.
         * Revoke-then-grant within one tick rather than a diff: nothing resolves in between, and it
         * cannot leave a stale grant.
         */
        private static void regrant(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                    ItemAugmentState state, long tick, int tps)
        {
            for (String source : state.granted()) ModGrant.revoke(commandBuffer, ref, source);
            for (String source : state.abilityGranted()) AbilityApi.revokeAll(commandBuffer, ref, source);

            List<String> placed = null;
            List<String> learned = null;
            // Ability7 modifiers have one stack count per id, not rows per source, so every slot's stacks are summed
            // here and set once below.
            Map<String, Integer> a7 = null;
            for (int slot = 0; slot < state.count(); slot++)
            {
                ItemStack stack = state.stackAt(slot);
                String place = state.placeAt(slot);
                ItemPlaces.Kind kind = state.kindAt(slot);

                // Augments use the older Held/Worn/Any vocabulary; stowed slots are out of scope.
                boolean held = kind == ItemPlaces.Kind.HELD;
                AbilityAugmentExtension augments = kind == ItemPlaces.Kind.STOWED ? null : ItemAugments.of(stack);
                if (augments != null && augments.appliesWhen(held))
                {
                    for (AbilityAugmentExtension.Grant grant : augments.grants())
                    {
                        if (!grant.isResolved())
                        {
                            ItemAugments.warnUnresolved(stack, grant);
                            continue;
                        }
                        if (Ability7Api.hasModifier(grant.modId()))
                        {
                            if (a7 == null) a7 = new LinkedHashMap<>(4);
                            a7.merge(grant.modId(), Math.max(1, grant.stacks()), Integer::sum);
                            continue;
                        }
                        // The slot is part of the source, so two copies of an item stack (the mod's own
                        // ceiling still applies).
                        String source = SOURCE_PREFIX + slot + ":" + grant.modId();
                        if (!ModGrant.of(source, grant.modId()).stacks(grant.stacks()).grant(commandBuffer, ref, tick, tps))
                            continue;

                        if (placed == null) placed = new ArrayList<>(4);
                        placed.add(source);
                    }
                }

                String source = SOURCE_PREFIX + slot;
                if (grantFrom(commandBuffer, ref, tick, stack, place, kind, source))
                {
                    if (learned == null) learned = new ArrayList<>(4);
                    learned.add(source);
                }
            }

            // The stowed half: abilities only, no augments.
            for (int slot = 0; slot < state.stowedCount(); slot++)
            {
                ItemStack stack = state.stowedStackAt(slot);
                if (stack == null) continue;

                String source = STOWED_SOURCE_PREFIX + slot;
                if (grantFrom(commandBuffer, ref, tick, stack, state.stowedPlaceAt(slot),
                    ItemPlaces.Kind.STOWED, source))
                {
                    if (learned == null) learned = new ArrayList<>(4);
                    learned.add(source);
                }
            }

            state.setGranted(placed != null ? placed.toArray(new String[0]) : null);
            state.setAbilityGranted(learned != null ? learned.toArray(new String[0]) : null);
            regrantA7(commandBuffer, ref, state, a7);
        }

        /**
         * Sets the Ability7 modifiers the items call for and takes off the ones they no longer do. The first pass on
         * an entity has no memory of what it set last session, so it clears every Ability7 id an Augments grant names.
         */
        private static void regrantA7(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, ItemAugmentState state,
                                      @Nullable Map<String, Integer> a7)
        {
            Store<EntityStore> store = commandBuffer.getStore();
            String[] before = state.a7Granted();
            Iterable<String> lift = before != null ? java.util.Arrays.asList(before) : ItemAugments.namedMods();
            for (String id : lift)
            {
                if ((a7 == null || !a7.containsKey(id)) && Ability7Api.hasModifier(id)) Ability7Api.setModifier(store, commandBuffer, ref, id, 0);
            }
            if (a7 == null)
            {
                state.setA7Granted(null);
                return;
            }
            for (Map.Entry<String, Integer> e : a7.entrySet()) Ability7Api.setModifier(store, commandBuffer, ref, e.getKey(), e.getValue());
            state.setA7Granted(a7.keySet().toArray(new String[0]));
        }

        /**
         * Places whatever one stack hands over from where it is.
         *
         * @return whether anything was granted, so the caller remembers the source
         */
        private static boolean grantFrom(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, long tick,
                                         ItemStack stack, String place, ItemPlaces.Kind kind, String source)
        {
            boolean any = false;

            // The item's inline ability; the id comes from the declaration, not the stack, since a
            // per-stack override could name something never compiled.
            ItemAbilityExtension inline = ItemAbilities.inlineOf(stack);
            if (inline != null && inline.appliesIn(place, kind))
            {
                String abilityId = ItemAbilities.declaredIdOf(stack, inline);
                if (abilityId != null)
                {
                    // Gate-waived: an item's grant is about the item, not the bearer (AbilityGrantExtension).
                    AbilityApi.grant(commandBuffer, ref, tick, abilityId, inline.level(), source);
                    any = true;
                }
            }

            // Ability ids it merely names.
            AbilityGrantExtension grants = ItemAbilities.grantsOf(stack);
            if (grants != null && grants.appliesIn(place, kind))
            {
                for (AbilityGrantExtension.Grant grant : grants.grants())
                {
                    if (!grant.isResolved()) continue;

                    AbilityApi.grant(commandBuffer, ref, tick, grant.ability(), grant.level(), source);
                    any = true;
                }
            }
            return any;
        }
    }
}
