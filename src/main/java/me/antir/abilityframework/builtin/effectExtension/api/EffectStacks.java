package me.antir.abilityframework.builtin.effectExtension.api;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import me.antir.abilityframework.builtin.effectExtension.components.EffectStacksComponent;
import me.antir.abilityframework.builtin.effectExtension.data.EffectExtensions;
import me.antir.abilityframework.builtin.effectExtension.data.StackingExtension;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Read/write facade for effect stacks — "this hit put another point of poison into that arm; has it
 * reached the threshold where the poison actually takes hold?"
 *
 * <p>The {@code slot} argument is opaque: pass 0 when an effect stacks per-entity, or any caller-chosen
 * int to keep independent counts against sub-targets (a limb id, a body zone, a damage school). The
 * framework never interprets it.
 *
 * <p>All tuning comes from the effect's own {@link StackingExtension}; an effect with no
 * {@code "Stacking"} block behaves as {@code MaxStacks=1, TriggerAt=1} — i.e. it applies on the first
 * hit, exactly as it does today. So adding the extension to an effect is opt-in and changes nothing
 * until authored.
 */
public final class EffectStacks
{
    private EffectStacks() {}

    /** Fallback when an effect declares no {@code "Stacking"} block: one hit, applies immediately. */
    private static final StackingExtension DEFAULT = new StackingExtension();

    @Nonnull
    public static StackingExtension config(int effectIndex)
    {
        StackingExtension ext = EffectExtensions.get(effectIndex, StackingExtension.KEYED_CODEC);
        return ext != null ? ext : DEFAULT;
    }

    @Nonnull
    public static StackingExtension config(@Nullable String effectId)
    {
        StackingExtension ext = EffectExtensions.get(effectId, StackingExtension.KEYED_CODEC);
        return ext != null ? ext : DEFAULT;
    }

    /** Current stacks on a slot, 0 when none. */
    public static int get(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> store, int effectIndex, int slot)
    {
        EffectStacksComponent stacks = store.getComponent(ref, EffectStacksComponent.getComponentType());
        return stacks != null ? stacks.get(effectIndex, slot) : 0;
    }

    /**
     * Adds stacks to a slot and returns the new count, clamped to {@code MaxStacks} and refreshing the
     * decay timer. Attaches the component on first use.
     */
    public static int add(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> store,
                          @Nonnull CommandBuffer<EntityStore> commandBuffer, int effectIndex, int slot, int count)
    {
        if (count <= 0) return get(ref, store, effectIndex, slot);

        StackingExtension cfg = config(effectIndex);
        EffectStacksComponent stacks = PendingComponents.ensure(store, commandBuffer, ref, EffectStacksComponent.getComponentType());

        // A write can land before the decay sweep first visits a just-loaded carrier, so the deadline
        // it reads below has to be absolute by now.
        long tickNow = store.getExternalData().getWorld().getTick();
        stacks.rebase(tickNow);
        stacks.stampTick(tickNow);

        int previous = stacks.get(effectIndex, slot);
        int updated = Math.min(cfg.getMaxStacks(), previous + count);
        stacks.set(effectIndex, slot, updated);

        // Escalation fires on ARRIVAL at the ceiling, not on every application once there — otherwise
        // a slot pinned at max would re-apply the escalation on every subsequent hit.
        if (cfg.escalates() && updated >= cfg.getMaxStacks() && previous < cfg.getMaxStacks())
        {
            applyEffect(ref, commandBuffer, cfg.getAtMaxApply());
        }

        if (cfg.decays())
        {
            // RefreshOnApply pushes the whole slot's timer out; otherwise only seed it once, so the
            // slot decays on a fixed cadence from its FIRST stack regardless of later hits.
            long next = tickNow + decayTicks(store, cfg);
            if (cfg.isRefreshOnApply() || stacks.getDecayAt(effectIndex, slot) <= 0L)
            {
                stacks.setDecayAt(effectIndex, slot, next);
            }
        }
        return updated;
    }

    /**
     * As {@link #add}, returning whether the slot has now reached the effect's {@code TriggerAt}
     * threshold — the signal to actually apply the effect.
     */
    public static boolean addAndCheckTrigger(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> store,
                                             @Nonnull CommandBuffer<EntityStore> commandBuffer,
                                             int effectIndex, int slot, int count)
    {
        return add(ref, store, commandBuffer, effectIndex, slot, count) >= config(effectIndex).getTriggerAt();
    }

    /**
     * Applies an effect asset by id to {@code ref}. Used by the {@code AtMaxApply} escalation; silently
     * does nothing when the id names no asset or the carrier has no effect controller, so a typo in an
     * authored escalation degrades to "no escalation" rather than breaking the stack write itself.
     */
    public static void applyEffect(@Nonnull Ref<EntityStore> ref, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                                   @Nullable String effectId)
    {
        if (effectId == null || effectId.isBlank() || !ref.isValid()) return;

        int index = EntityEffect.getAssetMap().getIndex(effectId);
        if (index == Integer.MIN_VALUE || index < 0) return;

        EntityEffect asset = EntityEffect.getAssetMap().getAsset(index);
        if (asset == null) return;

        // Queued, not immediate — see EntityEffects. Stacks are written from damage handlers, which
        // run with the engine mid-iteration over the effect map whenever the hit was effect DoT.
        EntityEffects.apply(ref, commandBuffer, asset);
    }

    /** Clears one slot. */
    public static void clear(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> store, int effectIndex, int slot)
    {
        EffectStacksComponent stacks = store.getComponent(ref, EffectStacksComponent.getComponentType());
        if (stacks != null) stacks.set(effectIndex, slot, 0);
    }

    /** Clears every slot belonging to one effect — call when the effect triggers or is removed. */
    public static void clearEffect(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> store, int effectIndex)
    {
        EffectStacksComponent stacks = store.getComponent(ref, EffectStacksComponent.getComponentType());
        if (stacks != null) stacks.clearEffect(effectIndex);
    }

    /** Decay period in ticks, at least 1 so a tiny authored value can't spin the sweep. */
    public static int decayTicks(@Nonnull ComponentAccessor<EntityStore> store, @Nonnull StackingExtension cfg)
    {
        int tps = store.getExternalData().getWorld().getTps();
        return Math.max(1, Math.round(cfg.getDecayPerStackSeconds() * tps));
    }
}
