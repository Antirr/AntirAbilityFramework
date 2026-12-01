package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTaming;

/**
 * Summon init that turns a summon into a TAMING summon (design: taming split off {@code SummonNpc}
 * into a JSON {@code Init} block). Stamps the spawned summon's {@link SummonTaming} with the capture
 * knobs and resolves its starting {@code tamed} flag against the owner's {@link TameData} memory
 * — a taming summon spawns hostile unless the owner has already tamed this summonable, in which case
 * it spawns allied. A summon with NO {@code TamingInit} is a plain ally (spawns tamed). The spawn
 * attitude follows from the resulting {@code tamed} flag (via {@link
 * me.antir.abilityframework.systems.construct.SummonAttitudeSystem}).
 *
 * <pre>
 * "Init": [ { "Type": "Taming" } ]                              // Conquer: kill it to tame
 * "Init": [ { "Type": "Taming", "CaptureThreshold": 0.3 } ]     // Subdue: capture at &le;30% health
 * "Init": [ { "Type": "Taming", "CaptureThreshold": 0.3, "TameOnDeath": true } ] // either
 * </pre>
 */
public class TamingInit implements SummonInit
{
    public static final BuilderCodec<TamingInit> CODEC = BuilderCodec.builder(TamingInit.class, TamingInit::new)
        .<Float>append(new KeyedCodec<>("CaptureThreshold", Codec.FLOAT), (i, v) -> i.captureThreshold = v, i -> i.captureThreshold)
        .documentation("Health fraction at/below which the owner may capture it alive; 0 = kill to tame (Conquer).").add()
        .append(new KeyedCodec<>("TameOnDeath", Codec.BOOLEAN), (i, v) -> i.tameOnDeath = v != null && v, i -> i.tameOnDeath)
        .documentation("Also tame on the owner's killing blow (always true at CaptureThreshold 0).").add()
        .build();

    private float captureThreshold;
    private boolean tameOnDeath;

    public TamingInit() {}

    public TamingInit(float captureThreshold, boolean tameOnDeath)
    {
        this.captureThreshold = captureThreshold;
        this.tameOnDeath = tameOnDeath;
    }

    @Override
    public void initHolder(SummonContext ctx)
    {
        ctx.taming.captureThreshold = captureThreshold;
        ctx.taming.tameOnDeath = tameOnDeath;

        // A taming summon starts untamed unless the owner has already tamed this summonable.
        boolean tamed = false;
        if (ctx.owner != null)
        {
            AbilityData ownerData = ctx.store.getComponent(ctx.owner, AbilityData.getComponentType());
            tamed = TameData.isTamed(ownerData, ctx.abilityId);
        }
        ctx.taming.tamed = tamed;
    }
}
