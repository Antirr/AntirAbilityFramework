package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Activates the ability when a caster stat CROSSES a threshold — edge-triggered, so it
 * fires once when the line is crossed and re-arms only after the stat recovers past it
 * (the crossing bookkeeping lives per ability id on AbilityCooldowns, driven by the polling
 * {@code TriggerSystems.StatThreshold} system). Exactly one direction per trigger:
 *
 * <pre>
 * {"Type":"OnStatThreshold","Stat":"Health","Below":0.2,"Unit":"Percent"}  // dropped under 20% max
 * {"Type":"OnStatThreshold","Stat":"Health","Below":10}                     // dropped under 10 (absolute default)
 * {"Type":"OnStatThreshold","Stat":"Stamina","AtLeast":0.5,"Unit":"Percent"}// recovered to >= 50% max
 * </pre>
 *
 * <p>The value is the caster's own stat; the ability seeds no target, so a low-health
 * self-buff is Self-targeted Execute. Pair with a Cooldown to bound re-fires.
 */
public class OnStatThresholdTrigger extends EventTrigger<Void>
{
    public static final BuilderCodec<OnStatThresholdTrigger> CODEC = BuilderCodec.builder(OnStatThresholdTrigger.class, OnStatThresholdTrigger::new, Trigger.ABSTRACT_CODEC)
        .append(new KeyedCodec<>("Stat", com.hypixel.hytale.codec.Codec.STRING, true), (t, v) -> t.statId = v, t -> t.statId)
        .documentation("The caster stat to watch (an EntityStatType id: Health, Stamina, CursedEnergy, ...).").add()
        .append(new KeyedCodec<>("Below", ScaledFloat.CODEC), (t, v) -> t.below = v, t -> t.below)
        .documentation("Fires when the value drops UNDER this. Absolute, or a [0,1] fraction when Unit=Percent.").add()
        .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (t, v) -> t.atLeast = v, t -> t.atLeast)
        .documentation("Fires when the value rises to/over this. Absolute, or a [0,1] fraction when Unit=Percent.").add()
        .append(new KeyedCodec<>("Unit", ThresholdUnit.CODEC), (t, v) -> t.unit = v, t -> t.unit)
        .documentation("Absolute (default) reads the raw stat amount; Percent reads current/max in [0,1].").add()
        .build();

    private String statId;
    private int stat = Integer.MIN_VALUE;
    private ScaledFloat below;
    private ScaledFloat atLeast;
    private ThresholdUnit unit = ThresholdUnit.ABSOLUTE;

    @Override
    public TriggerFamily<Void> family() {
        return TriggerFamily.ON_STAT_THRESHOLD;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (statId == null)
        {
            ctx.error("OnStatThreshold is missing its \"Stat\"");
            return;
        }
        stat = ctx.assetIndex(EntityStatType.getAssetMap(), "entity stat", "Stat", statId);
        if (below != null) below.resolve(ctx, "Below");
        if (atLeast != null) atLeast.resolve(ctx, "AtLeast");
        if ((below == null) == (atLeast == null))
            ctx.error("OnStatThreshold needs exactly one of \"Below\" or \"AtLeast\" (one crossing direction per trigger)");
    }

    /** The resolved stat index this trigger reads. */
    public int statIndex() {
        return stat;
    }

    /**
     * Whether the threshold condition holds for the given current/max stat right now (the
     * poller edge-detects the false→true transition and fires on it).
     */
    public boolean meets(int level, float current, float max)
    {
        float value = unit == ThresholdUnit.PERCENT ? (max > 0.0f ? current / max : 0.0f) : current;
        return below != null ? value < below.get(level) : value >= atLeast.get(level);
    }
}
