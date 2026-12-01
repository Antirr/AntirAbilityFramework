package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

/**
 * Hold-to-charge phase (design doc 4.2/12). The input side (hold + release) is the
 * CastAbility interaction; this block defines how the held seconds gate and scale the
 * cast: releases under MinSeconds are denied, and chargeFraction =
 * clamp(held / MaxSeconds) feeds ChargeScale-flagged action values.
 */
public class ChargePhaseDef
{
    public static final BuilderCodec<ChargePhaseDef> CODEC = BuilderCodec.builder(ChargePhaseDef.class, ChargePhaseDef::new)
        .append(new KeyedCodec<>("MinSeconds", ScaledFloat.CODEC), (d, v) -> d.minSeconds = v, d -> d.minSeconds)
        .documentation("Releases held shorter than this are denied.")
        .add()
        .append(new KeyedCodec<>("MaxSeconds", ScaledFloat.CODEC), (d, v) -> d.maxSeconds = v, d -> d.maxSeconds)
        .documentation("Held seconds at which chargeFraction reaches 1.0.")
        .add()
        .build();

    private ScaledFloat minSeconds = ScaledFloat.of(0.0f);
    private ScaledFloat maxSeconds = ScaledFloat.of(0.0f);

    public ChargePhaseDef()
    {
    }

    public ChargePhaseDef(ScaledFloat minSeconds, ScaledFloat maxSeconds)
    {
        this.minSeconds = minSeconds;
        this.maxSeconds = maxSeconds;
    }

    public void link(LinkContext ctx, String name)
    {
        ctx.push(name);
        minSeconds.resolve(ctx, "MinSeconds");
        minSeconds.validateRange(ctx, "MinSeconds", 0.0f, Float.MAX_VALUE);
        maxSeconds.resolve(ctx, "MaxSeconds");
        maxSeconds.validateRange(ctx, "MaxSeconds", 0.0f, Float.MAX_VALUE);
        ctx.pop();
    }

    public ScaledFloat minSeconds() {
        return minSeconds;
    }

    public ScaledFloat maxSeconds() {
        return maxSeconds;
    }
}
