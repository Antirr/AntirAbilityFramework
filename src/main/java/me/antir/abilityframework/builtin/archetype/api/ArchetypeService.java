package me.antir.abilityframework.builtin.archetype.api;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.archetype.component.ArchetypeComponent;
import me.antir.abilityframework.builtin.archetype.data.IArchetype;
import me.antir.abilityframework.builtin.archetype.api.events.ArchetypeEvents;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeReapplySystem;
import me.antir.abilityframework.builtin.archetype.data.ArchetypeSlot;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeSlotSystem;
import me.antir.abilityframework.builtin.archetype.data.ArchetypeSlots;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeMembershipSystem;
import me.antir.abilityframework.builtin.archetype.systems.ArchetypeXpSystem;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static me.antir.abilityframework.builtin.archetype.ArchetypesModule.getAssetMap;

public final class ArchetypeService
{
    private ArchetypeService() {}

    @Nullable
    public static IArchetype get(@Nonnull String id)
    {
        IndexedLookupTableAssetMap<String, IArchetype> map = getAssetMap();
        return map != null ? map.getAsset(id) : null;
    }

    @Nullable
    public static IArchetype get(int index)
    {
        IndexedLookupTableAssetMap<String, IArchetype> map = getAssetMap();
        return map != null ? map.getAsset(index) : null;
    }

    /** Returns the integer index for {@code id}, or {@code -1} if not registered. */
    public static int getIndex(@Nonnull String id)
    {
        IndexedLookupTableAssetMap<String, IArchetype> map = getAssetMap();
        return map != null ? map.getIndexOrDefault(id, -1) : -1;
    }

    public static Collection<IArchetype> all()
    {
        IndexedLookupTableAssetMap<String, IArchetype> map = getAssetMap();
        if (map == null) return List.of();
        List<IArchetype> result = new ArrayList<>();
        for (int i = 0; i < map.getNextIndex(); i++)
        {
            IArchetype a = map.getAsset(i);
            if (a != null) result.add(a);
        }
        return result;
    }

    /**
     * Grants an archetype to an entity: records it on {@link ArchetypeComponent}, calls
     * {@link IArchetype#onGranted}, and fires {@link ArchetypeEvents.Granted}.
     * No-ops if the entity already has this archetype or the archetype is not in the asset map.
     */
    public static void grant(@Nonnull IArchetype archetype, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        int index = getIndex(archetype.getId());
        if (index < 0) return;

        ArchetypeComponent comp = store.getComponent(ref, ArchetypeComponent.getComponentType());
        if (comp == null || comp.has(index)) return;

        comp.add(index);
        archetype.onGranted(ref, store, cmd);
        store.invoke(ref, new ArchetypeEvents.Granted(index, archetype));
        // Last, so a gate testing "do they hold Limitless" is asked only once the technique's own
        // grant has finished handing out whatever it hands out.
        ArchetypeSignals.archetypeChanged(cmd, ref, archetype.getId());
    }

    /**
     * Same grant, for callers with no {@link CommandBuffer} — a command, a UI callback, a quest
     * reward. Dispatches {@link ArchetypeEvents.MembershipRequest}, which
     * {@link ArchetypeMembershipSystem} turns back into the call above once the ECS has a buffer to
     * hand it. The entity must already carry an {@link ArchetypeComponent}.
     *
     * <p>Unlike {@link #changeSlot}, this is additive: existing archetypes are left alone, so an
     * entity can hold several of the same kind at once.
     */
    public static void grant(@Nonnull IArchetype archetype, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store)
    {
        int index = getIndex(archetype.getId());
        if (index < 0) return;
        store.invoke(ref, new ArchetypeEvents.MembershipRequest(index, true));
    }

    /**
     * Revokes an archetype: calls {@link IArchetype#onRevoked}, removes it from
     * {@link ArchetypeComponent}, and fires {@link ArchetypeEvents.Revoked}.
     * No-ops if the entity does not have this archetype.
     */
    public static void revoke(@Nonnull IArchetype archetype, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        int index = getIndex(archetype.getId());
        if (index < 0) return;

        ArchetypeComponent comp = store.getComponent(ref, ArchetypeComponent.getComponentType());
        if (comp == null || !comp.has(index)) return;

        archetype.onRevoked(ref, store, cmd);
        comp.remove(index);
        store.invoke(ref, new ArchetypeEvents.Revoked(index, archetype));
        // Losing an archetype is as much a change as gaining one: an "Absent" gate opens on it.
        ArchetypeSignals.archetypeChanged(cmd, ref, archetype.getId());
    }

    /** Convenience overload — looks up the archetype by index before revoking. */
    public static void revoke(int index, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        IArchetype archetype = get(index);
        if (archetype != null) revoke(archetype, ref, store, cmd);
    }

    /**
     * Same revoke, for callers with no {@link CommandBuffer} — the counterpart to
     * {@link #grant(IArchetype, Ref, Store)}. Drops this one archetype and leaves the entity's other
     * memberships untouched.
     */
    public static void revoke(@Nonnull IArchetype archetype, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store)
    {
        int index = getIndex(archetype.getId());
        if (index < 0) return;
        store.invoke(ref, new ArchetypeEvents.MembershipRequest(index, false));
    }

    // ======================== SLOTS ========================

    /**
     * Dispatches an {@link ArchetypeEvents.Changed} moving {@code slot} to {@code newIndex}, reading
     * the current index off the entity so callers never thread it through themselves. The swap is
     * performed by {@link ArchetypeSlotSystem}; pass {@code -1} to clear the slot.
     *
     * <p>Dispatches even when the index is unchanged: re-selecting the occupant a slot already holds
     * means "re-apply this", which matters when the archetype's effects depend on state that has
     * moved underneath it.
     */
    public static void changeSlot(@Nonnull ArchetypeSlot slot, int newIndex, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store) {
        store.invoke(ref, new ArchetypeEvents.Changed(slot, slot.getIndex(ref, store), newIndex));
    }

    /** Convenience overload for callers that only hold the slot id. No-ops if the id is not registered. */
    public static void changeSlot(@Nonnull String slotId, int newIndex, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store)
    {
        ArchetypeSlot slot = ArchetypeSlots.get(slotId);
        if (slot != null) changeSlot(slot, newIndex, ref, store);
    }

    /**
     * Same slot change, for callers running INSIDE the ECS — a system tick, an interaction, an
     * event handler. {@code Store.invoke} drains a buffer of its own on the way out, which the
     * enclosing dispatch forbids ("Store is currently processing!"); the tick's buffer reuses it.
     * The index read still goes through the store, which is legal — only writes are gated.
     */
    public static void changeSlot(@Nonnull ArchetypeSlot slot, int newIndex, @Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> cmd) {
        cmd.invoke(ref, new ArchetypeEvents.Changed(slot, slot.getIndex(ref, cmd.getStore()), newIndex));
    }

    /** Convenience overload for callers that only hold the slot id. No-ops if the id is not registered. */
    public static void changeSlot(@Nonnull String slotId, int newIndex, @Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        ArchetypeSlot slot = ArchetypeSlots.get(slotId);
        if (slot != null) changeSlot(slot, newIndex, ref, cmd);
    }

    /**
     * Recomputes the effects of whatever currently occupies {@code slot} — revoke then re-grant the
     * same archetype — without changing the slot's index or its {@link ArchetypeComponent}
     * membership. Used when something the archetype's effects depend on has moved underneath it
     * (a trait that suppresses stat bonuses, a dependent slot changing).
     *
     * <p>Current stat values are snapshotted across the revoke/grant pair and restored afterwards,
     * clamped into the recomputed range. A re-apply is a recomputation of an archetype's
     * <em>effects</em>, not an event in the entity's life, so it must not move the entity's live
     * values: without this, the revoke drops every {@code Max} modifier the archetype owns and the
     * engine clamps current down to the reduced max, while a grant path that tops the stat up (the
     * grade bonuses fill Health/Stamina/CursedEnergy on promotion) hands out a free heal. Both are
     * wrong here — the join hook re-applies every identity slot, so either one rewrites the
     * player's health every login.
     */
    public static void reapplySlot(@Nonnull ArchetypeSlot slot, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        IArchetype archetype = slot.resolve(slot.getIndex(ref, store));
        if (archetype == null) return;

        float[] snapshot = snapshotStatValues(ref, cmd);

        archetype.onRevoked(ref, store, cmd);
        archetype.onGranted(ref, store, cmd);

        restoreStatValues(ref, cmd, snapshot);
    }

    /**
     * Reads every current stat value off the entity, indexed by stat index. Returns {@code null}
     * when the entity has no {@link EntityStatMap} — nothing to preserve.
     */
    @Nullable
    private static float[] snapshotStatValues(@Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        EntityStatMap statMap = cmd.getComponent(ref, EntityStatMap.getComponentType());
        if (statMap == null) return null;

        float[] snapshot = new float[statMap.size()];
        for (int i = 0; i < snapshot.length; i++)
        {
            EntityStatValue value = statMap.get(i);
            snapshot[i] = value != null ? value.get() : Float.NaN;
        }
        return snapshot;
    }

    /**
     * Writes a {@link #snapshotStatValues} snapshot back, clamped into each stat's recomputed
     * min/max. Stats that were absent at snapshot time, that have since disappeared, or that the
     * archetype left where they already were are skipped, so this issues no redundant stat updates.
     */
    private static void restoreStatValues(@Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> cmd, @Nullable float[] snapshot)
    {
        if (snapshot == null) return;

        EntityStatMap statMap = cmd.getComponent(ref, EntityStatMap.getComponentType());
        if (statMap == null) return;

        boolean changed = false;
        for (int i = 0; i < snapshot.length; i++)
        {
            if (Float.isNaN(snapshot[i])) continue;

            EntityStatValue value = statMap.get(i);
            if (value == null) continue;

            float restored = Math.min(Math.max(snapshot[i], value.getMin()), value.getMax());
            if (restored == value.get()) continue;

            statMap.setStatValue(i, restored);
            changed = true;
        }

        if (changed) statMap.update();
    }

    /**
     * Same re-apply, for callers with no {@link CommandBuffer} — a player-join hook, a UI callback,
     * a command. Dispatches {@link ArchetypeEvents.Reapply}, which {@link ArchetypeReapplySystem}
     * turns back into the call above once the ECS has a buffer to hand it.
     *
     * <p>Use this on join and after any cleanup that clears the stores archetype effects are written
     * into: a slot the entity still holds keeps reading as granted, so nothing else will ever put
     * its bonuses back.
     */
    public static void reapplySlot(@Nonnull ArchetypeSlot slot, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store) {
        store.invoke(ref, new ArchetypeEvents.Reapply(slot));
    }

    /** Convenience overload for callers that only hold the slot id. No-ops if the id is not registered. */
    public static void reapplySlot(@Nonnull String slotId, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store)
    {
        ArchetypeSlot slot = ArchetypeSlots.get(slotId);
        if (slot != null) reapplySlot(slot, ref, store);
    }

    /**
     * Adds XP to a masterable archetype. If the level changes, calls
     * {@link IArchetype#onMasteryLevelUp} and fires {@link ArchetypeEvents.MasteryLevelUp}.
     * No-ops if the archetype is not masterable or not granted to this entity.
     */
    public static void addXp(@Nonnull IArchetype archetype, int amount, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> cmd)
    {
        if (!archetype.isMasterable()) return;

        int index = getIndex(archetype.getId());
        if (index < 0) return;

        ArchetypeComponent comp = store.getComponent(ref, ArchetypeComponent.getComponentType());
        if (comp == null || !comp.has(index)) return;

        int oldLevel = comp.getLevel(index);
        comp.addXp(index, amount);
        int newLevel = comp.getLevel(index);

        if (newLevel != oldLevel)
        {
            archetype.onMasteryLevelUp(oldLevel, newLevel, ref, store, cmd);
            // Through the buffer, not the store: this overload is the in-system one, and
            // Store.invoke drains a buffer of its own on the way out — which the enclosing
            // dispatch forbids ("Store is currently processing!").
            cmd.invoke(ref, new ArchetypeEvents.MasteryLevelUp(index, archetype, oldLevel, newLevel));
            // On the LEVEL, not on every award. Mastery XP arrives a few points at a time from
            // ordinary play, and a gate reads the level — waking it on each award would re-test
            // every technique gate in the world for a number that had not moved.
            ArchetypeSignals.archetypeChanged(cmd, ref, archetype.getId());
        }
    }

    /**
     * Same XP grant, for callers with no {@link CommandBuffer} — a command, a quest completion, a UI
     * grant. Dispatches {@link ArchetypeEvents.XpRequest}, which {@link ArchetypeXpSystem} turns back
     * into the call above once the ECS has a buffer to hand it.
     *
     * <p>Dispatch is synchronous, so the entity's XP and level read back updated as soon as this
     * returns.
     */
    public static void addXp(@Nonnull IArchetype archetype, int amount, @Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store)
    {
        int index = getIndex(archetype.getId());
        if (index < 0) return;
        store.invoke(ref, new ArchetypeEvents.XpRequest(index, amount));
    }
}
