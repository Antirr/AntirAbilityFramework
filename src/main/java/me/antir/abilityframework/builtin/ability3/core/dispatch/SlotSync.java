package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.component.ResolvedSlots;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The per-slot client-sync seam (moves-runners-dispatch design 8 / open question 11.2):
 * ResolvedSlots.generation bumps when a slot's MEANING changes (override written, combo
 * hint armed, variant bit flipped); SlotSyncSystem diffs once per tick and notifies the
 * listeners registered here.
 *
 * <p><b>Client-protocol reality:</b> charge thresholds ({@code chargedNext}) live in
 * INTERACTION assets, which are global — a per-player mid-session threshold change can
 * only reach a vanilla client by swapping the held item / its interaction asset (the
 * STO moveset re-equip trick). That swap is content policy, so it lives in a listener,
 * not the framework. Server-side charging needs no sync at all: CastAbility's
 * synthesized ceiling + indefinite hold lets every press hold, and the held seconds
 * gate/scale against the resolved move's hoisted charge window on release.
 *
 * <p>{@link #chargeProfile} is the read side listeners use: the charge window of
 * whatever a slot resolves to right now.
 */
public final class SlotSync
{
    /** A slot's current charge window; {@code maxSeconds <= 0} = not chargeable. */
    public record ChargeProfile(float minSeconds, float maxSeconds, float[] thresholds)
    {
        public static final ChargeProfile NONE = new ChargeProfile(0.0f, 0.0f, null);

        public boolean chargeable() {
            return maxSeconds > 0.0f;
        }
    }

    /** Notified (on the world thread) after an entity's slot state changed. */
    @FunctionalInterface
    public interface Listener
    {
        void onSlotsChanged(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                            Ref<EntityStore> entity, ResolvedSlots slots);
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private SlotSync() {}

    public static void addListener(Listener listener)
    {
        LISTENERS.add(listener);
    }

    public static void removeListener(Listener listener)
    {
        LISTENERS.remove(listener);
    }

    public static boolean hasListeners() {
        return !LISTENERS.isEmpty();
    }

    public static void notifyChanged(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                     Ref<EntityStore> entity, ResolvedSlots slots)
    {
        for (Listener listener : LISTENERS)
            listener.onSlotsChanged(store, commandBuffer, entity, slots);
    }

    /**
     * The charge window of whatever {@code ordinal} resolves to for this entity right
     * now: the selected ability's move on that slot (override-aware), or its timeline
     * main for the slotless Focus press. {@link ChargeProfile#NONE} when nothing
     * chargeable resolves.
     */
    public static ChargeProfile chargeProfile(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                              Ref<EntityStore> entity, int ordinal)
    {
        AbilityLoadout loadout = commandBuffer.getComponent(entity, AbilityLoadout.getComponentType());
        if (loadout == null) return ChargeProfile.NONE;
        String abilityId = loadout.selectedAbilityId(commandBuffer, entity);
        if (abilityId.isEmpty()) return ChargeProfile.NONE;
        AbilityProgram program = AbilityDefinitions.programFor(commandBuffer, entity, abilityId);
        if (program == null) return ChargeProfile.NONE;
        int slot = AbilityBooks.slotOf(commandBuffer, entity, abilityId);
        if (slot < 0) return ChargeProfile.NONE;
        int level = AbilityBooks.level(commandBuffer, entity, abilityId, program);

        AbilityProgram.Move move = null;
        if (program.hasMoves() && ordinal != SlotRegistry.FOCUS && ordinal != SlotRegistry.NONE)
        {
            int index = AbilityActivator.resolveMoveAtOrdinal(store, commandBuffer, entity, program, slot, ordinal);
            if (index >= 0) move = program.moves[index];
        }
        if (move == null) move = program.timeline[0];
        if (move.chargeMaxSeconds == null) return ChargeProfile.NONE;
        float max = move.chargeMaxSeconds.get(level);
        if (max <= 0.0f) return ChargeProfile.NONE;
        float min = move.chargeMinSeconds != null ? move.chargeMinSeconds.get(level) : 0.0f;
        float[] thresholds = move.chargeThresholds != null ? move.chargeThresholds : new float[] {max};
        return new ChargeProfile(min, max, thresholds);
    }
}
