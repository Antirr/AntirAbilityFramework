package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.scratch.AnimationSlots;
import me.antir.abilityframework.builtin.ability.data.fx.AnimationDebug;

import javax.annotation.Nonnull;
import java.util.Set;

/**
 * Finishes what the animation actions started: the deferred first clip of a session, the blend out of
 * a clip that has run its length, and the release that empties the slot.
 *
 * <ul>
 * <li>A newer play overwrites the slot row, so a superseded stage simply does not exist to fire; no
 *     sequence numbers needed.</li>
 * <li>Ordered after the cast systems so a clip played this tick is seen by this tick's bookkeeping.</li>
 * <li>The record is attached once and never removed, so this only writes fields; an entity with
 *     nothing owed costs one compare.</li>
 * </ul>
 */
public final class AnimationSystems
{
    /**
     * Seconds the neutral blend-out is shown before the slot is emptied. Kept short: while pending, the
     * Action slot holds a looping {@code Idle} that overrides locomotion animations.
     */
    public static final float RELEASE_SECONDS = 0.1f;

    private AnimationSystems() {}

    public static void register(@Nonnull ComponentRegistryProxy<EntityStore> entityRegistry) {
        entityRegistry.registerSystem(new Tick());
    }

    /** Ticks-worth of {@link #RELEASE_SECONDS}, never less than one. */
    public static int releaseTicks(int tps) {
        return Math.max(1, Math.round(RELEASE_SECONDS * tps));
    }

    public static final class Tick extends EntityTickingSystem<EntityStore>
    {
        @Nonnull
        private static final Query<EntityStore> QUERY = Archetype.of(AnimationSlots.getComponentType());

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of(new SystemDependency<>(Order.AFTER, AbilitySystems.Cast.class));
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            ComponentType<EntityStore, AnimationSlots> type = AnimationSlots.getComponentType();
            if (type == null) return;

            AnimationSlots slots = chunk.getComponent(entityIdx, type);
            if (slots == null) return;

            long tick = store.getExternalData().getWorld().getTick();

            // Common case: nothing owed right now costs one compare.
            if (tick < slots.nextDue()) return;

            int tps = store.getExternalData().getWorld().getTps();
            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);

            for (AnimationSlot slot : AnimationSlot.VALUES)
            {
                if (slots.dueTickOn(slot) > tick) continue;
                run(commandBuffer, self, slots, slot, tick, tps);
            }
        }

        /** Runs whatever a slot is due for, and arms whatever comes after it. */
        private static void run(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                AnimationSlots slots, AnimationSlot slot, long tick, int tps)
        {
            String clip = slots.clipOn(slot);
            String set = slots.setOn(slot);
            boolean sendToSelf = slots.selfOn(slot);

            switch (slots.stageOn(slot))
            {
                case AnimationSlots.PLAY ->
                {
                    // The real clip, one tick behind the warm-up that woke the overlay. Happens once
                    // per session; later plays go out immediately.
                    if (clip == null)
                    {
                        slots.clear(slot);
                        return;
                    }
                    AnimationUtils.playAnimation(self, slot, set, clip, sendToSelf, commandBuffer);

                    int clearTicks = slots.clearTicksOn(slot);
                    AnimationDebug.trace(commandBuffer, self, "t" + tick + " deferred play of '" + clip
                        + "' on " + slot + ", clear in " + (clearTicks > 0 ? clearTicks + "t" : "never"));

                    if (clearTicks > 0) slots.advance(slot, AnimationSlots.BLEND, tick + clearTicks);
                    else slots.advance(slot, AnimationSlots.IDLE, Long.MAX_VALUE);
                }
                case AnimationSlots.BLEND ->
                {
                    // Off the first-person overlay a plain stop is clean; a looping neutral would
                    // freeze the pose there.
                    if (slot != AnimationSlot.Action)
                    {
                        AnimationUtils.stopAnimation(self, slot, sendToSelf, commandBuffer);
                        AnimationDebug.trace(commandBuffer, self, "t" + tick + " clear: stopped " + slot);
                        slots.clear(slot);
                        return;
                    }

                    // Debug clear modes let a client that ignores one packet be caught with another.
                    // Default: blend into neutral (a hard stop snaps the arms) and release shortly
                    // after, before the looping neutral suppresses locomotion.
                    switch (AnimationDebug.clearMode())
                    {
                        case StopOnly ->
                        {
                            AnimationUtils.stopAnimation(self, slot, sendToSelf, commandBuffer);
                            AnimationDebug.trace(commandBuffer, self, "t" + tick + " clear[StopOnly]: stopped " + slot);
                            slots.clear(slot);
                        }
                        case IdleOnly ->
                        {
                            AnimationUtils.playAnimation(self, slot, set, AnimationSlots.NEUTRAL, sendToSelf, commandBuffer);
                            AnimationDebug.trace(commandBuffer, self, "t" + tick + " clear[IdleOnly]: played '"
                                + AnimationSlots.NEUTRAL + "' on " + slot + ", leaving it parked");
                            slots.clear(slot);
                        }
                        case None ->
                        {
                            AnimationDebug.trace(commandBuffer, self, "t" + tick + " clear[None]: stage reached, sending nothing");
                            slots.clear(slot);
                        }
                        default ->
                        {
                            AnimationUtils.playAnimation(self, slot, set, AnimationSlots.NEUTRAL, sendToSelf, commandBuffer);
                            AnimationDebug.trace(commandBuffer, self, "t" + tick + " clear: blending '"
                                + AnimationSlots.NEUTRAL + "' on " + slot + ", release in " + releaseTicks(tps) + "t");
                            slots.advance(slot, AnimationSlots.RELEASE, tick + releaseTicks(tps));
                        }
                    }
                }
                case AnimationSlots.RELEASE ->
                {
                    AnimationUtils.stopAnimation(self, slot, sendToSelf, commandBuffer);
                    AnimationDebug.trace(commandBuffer, self, "t" + tick + " release: stopped " + slot);
                    slots.clear(slot);
                }
                default -> slots.advance(slot, AnimationSlots.IDLE, Long.MAX_VALUE);
            }
        }
    }
}
