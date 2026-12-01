package me.antir.abilityframework.builtin.ability3.integration.triggervolumes;

import com.hypixel.hytale.builtin.triggervolumes.TriggerVolumesPlugin;
import com.hypixel.hytale.logger.HytaleLogger;

import java.util.logging.Level;

/**
 * Registers AAF's trigger-volume effect vocabulary into the engine's TriggerVolumes plugin
 * (the sanctioned {@code registerEffectType} seam) — the effects then decode from persisted
 * volumes, the editor tool, commands, and TriggerEffectAsset presets like any built-in.
 * Must run before the first world loads its volume resource, so persisted AAF effects decode.
 */
public final class VolumeEffects
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private VolumeEffects() {}

    public static void bootstrap()
    {
        try
        {
            TriggerVolumesPlugin plugin = TriggerVolumesPlugin.get();
            plugin.registerEffectType("AafCastAbility", CastAbilityEffect.class, CastAbilityEffect.CODEC);
            plugin.registerEffectType("AafRunActions", RunActionsEffect.class, RunActionsEffect.CODEC);
            // Content-specific volume effects (e.g. ARCANE's AafBarrierCapture) register through the same
            // TriggerVolumesPlugin seam from their own content plugin.
        }
        catch (Throwable t)
        {
            // TriggerVolumes is a builtin, but keep the framework bootable without it.
            LOGGER.at(Level.WARNING).withCause(t).log("TriggerVolumes unavailable — AAF volume effects not registered");
        }
    }
}
