package me.antir.abilityframework.builtin.effectExtension.api;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.OverlapBehavior;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.RemovalBehavior;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;

/**
 * The safe way to add or remove an entity effect from inside a system tick.
 *
 * <p><b>Why this exists.</b> {@code LivingEntityEffectSystem} ticks an entity by iterating
 * {@code EffectControllerComponent.activeEffects} — a {@code Int2ObjectOpenHashMap} — and, for every
 * effect with a {@code DamageCalculator}, dispatches that effect's damage-over-time from INSIDE that
 * loop via {@code commandBuffer.invoke(ref, damage)}. Store event dispatch is synchronous, so the
 * whole damage pipeline — every {@code DamageEventSystem}, and anything they in turn set off — runs
 * with a live iterator open over the victim's effect map.
 *
 * <p>Mutate that map there and the iterator breaks. fastutil captures the entry count when the
 * iterator is created; a removal leaves it expecting entries the table no longer holds, it walks off
 * the end into its (null) overflow list, and the world thread dies on
 * {@code NullPointerException: Cannot invoke "IntArrayList.getInt(int)" because "this.wrapped" is
 * null}. An addition that forces a rehash strands the iterator on the old table for the same result.
 * That is not a theoretical path: damage interrupts runners, a runner's {@code OnEnd} is arbitrary
 * authored actions, and "take my marker effect off" is what cleanup usually is.
 *
 * <p>So every mutation here is queued onto the {@link CommandBuffer} instead. Commands run FIFO once
 * the current system has finished — still this tick, but with no engine iterator open — which is the
 * same discipline {@code LivingEntityEffectSystem} applies to its own expiry removals (it collects
 * them during the loop and applies them after it).
 *
 * <p>Read-only queries ({@code hasEffect}) are unaffected and stay direct. What changes is that a
 * mutation is no longer visible to a {@code hasEffect} made later in the SAME system tick — which is
 * fine for the toggle patterns that read it, since those are separate presses ticks apart.
 *
 * <p>Callers holding a {@code Store} rather than a {@code CommandBuffer} (commands, login hooks) are
 * outside the tick loop entirely and may keep calling the controller directly.
 */
public final class EntityEffects
{
    private EntityEffects() {}

    // ======================== APPLY ========================
    /** Applies an effect at its authored duration and overlap behaviour. */
    public static void apply(@Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                             @Nonnull EntityEffect asset)
    {
        int index = EntityEffect.getAssetMap().getIndex(asset.getId());
        if (index == Integer.MIN_VALUE || index < 0) return;

        commandBuffer.run(store ->
        {
            if (!ref.isValid()) return;
            EffectControllerComponent controller = store.getComponent(ref, EffectControllerComponent.getComponentType());
            if (controller != null) controller.addEffect(ref, index, asset, store);
        });
    }

    /** Applies an effect with an overridden duration. */
    public static void apply(@Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                             int effectIndex, @Nonnull EntityEffect asset, float duration,
                             @Nonnull OverlapBehavior overlapBehavior)
    {
        if (effectIndex == Integer.MIN_VALUE || effectIndex < 0) return;

        commandBuffer.run(store ->
        {
            if (!ref.isValid()) return;
            EffectControllerComponent controller = store.getComponent(ref, EffectControllerComponent.getComponentType());
            if (controller != null) controller.addEffect(ref, effectIndex, asset, duration, overlapBehavior, store);
        });
    }

    /** Applies an effect that lasts until something takes it off — a marker, a stance, a toggle. */
    public static void applyInfinite(@Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                                     int effectIndex, @Nonnull EntityEffect asset)
    {
        if (effectIndex == Integer.MIN_VALUE || effectIndex < 0) return;

        commandBuffer.run(store ->
        {
            if (!ref.isValid()) return;
            EffectControllerComponent controller = store.getComponent(ref, EffectControllerComponent.getComponentType());
            if (controller != null) controller.addInfiniteEffect(ref, effectIndex, asset, store);
        });
    }

    // ======================== REMOVE ========================
    /**
     * Removes an effect using its own authored {@code RemovalBehavior}.
     *
     * <p>Resolved here rather than in the deferred command so an index naming no asset is dropped at
     * the call site — the controller's own lookup throws, and throwing out of a queued command would
     * surface a tick later with none of the context that caused it.
     */
    public static void remove(@Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                              int effectIndex)
    {
        if (effectIndex == Integer.MIN_VALUE || effectIndex < 0) return;

        EntityEffect asset = EntityEffect.getAssetMap().getAsset(effectIndex);
        if (asset == null) return;

        remove(ref, commandBuffer, effectIndex, asset.getRemovalBehavior());
    }

    /** Removes an effect with an explicit removal behaviour. */
    public static void remove(@Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                              int effectIndex, @Nonnull RemovalBehavior behavior)
    {
        if (effectIndex == Integer.MIN_VALUE || effectIndex < 0) return;

        commandBuffer.run(store ->
        {
            if (!ref.isValid()) return;
            EffectControllerComponent controller = store.getComponent(ref, EffectControllerComponent.getComponentType());
            if (controller != null) controller.removeEffect(ref, effectIndex, behavior, store);
        });
    }

    /** Takes every effect off the entity. */
    public static void clear(@Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        commandBuffer.run(store ->
        {
            if (!ref.isValid()) return;
            EffectControllerComponent controller = store.getComponent(ref, EffectControllerComponent.getComponentType());
            if (controller != null) controller.clearEffects(ref, store);
        });
    }
}
