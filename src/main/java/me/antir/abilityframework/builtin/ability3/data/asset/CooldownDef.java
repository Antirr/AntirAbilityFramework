package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/** {"Seconds": [6.0, 5.5, 5.0], "Charges": 2, "Persistent": false} — charges/persistence land in later phases. */
public class CooldownDef
{
    public static final BuilderCodec<CooldownDef> CODEC = BuilderCodec.builder(CooldownDef.class, CooldownDef::new)
        .append(new KeyedCodec<>("Seconds", ScaledFloat.CODEC, true), (d, v) -> d.seconds = v, d -> d.seconds)
        .add()
        .append(new KeyedCodec<>("Charges", ScaledFloat.CODEC), (d, v) -> d.chargesScaled = v, d -> d.chargesScaled)
        .documentation("Pool size (level-scaled; rounded to an int at use). 1 = plain cooldown.")
        .add()
        .append(new KeyedCodec<>("BetweenSeconds", ScaledFloat.CODEC), (d, v) -> d.betweenSeconds = v, d -> d.betweenSeconds)
        .documentation("Optional minimum gap between consecutive charge spends (a per-charge global cooldown); "
                + "omit for the classic pool where all charges can be spent instantly.")
        .add()
        .append(new KeyedCodec<>("Persistent", Codec.BOOLEAN), (d, v) -> d.persistent = v, d -> d.persistent)
        .add()
        .build();

    private ScaledFloat seconds = ScaledFloat.of(0.0f);
    private ScaledFloat chargesScaled = ScaledFloat.of(1.0f);
    private ScaledFloat betweenSeconds;
    private boolean persistent;

    public CooldownDef()
    {
    }

    public CooldownDef(ScaledFloat seconds, int charges)
    {
        this.seconds = seconds;
        this.chargesScaled = ScaledFloat.of((float) charges);
    }

    public void link(LinkContext ctx)
    {
        ctx.push("Cooldown");
        seconds.resolve(ctx, "Seconds");
        seconds.validateRange(ctx, "Seconds", 0.0f, Float.MAX_VALUE);
        chargesScaled.resolve(ctx, "Charges");
        chargesScaled.validateRange(ctx, "Charges", 0.0f, Float.MAX_VALUE);
        if (betweenSeconds != null)
        {
            betweenSeconds.resolve(ctx, "BetweenSeconds");
            betweenSeconds.validateRange(ctx, "BetweenSeconds", 0.0f, Float.MAX_VALUE);
        }
        ctx.pop();
    }

    public ScaledFloat seconds() {
        return seconds;
    }

    public int charges() {
        return Math.max(1, Math.round(chargesScaled.get(1)));
    }

    public ScaledFloat chargesScaled() {
        return chargesScaled;
    }

    public ScaledFloat betweenSeconds() {
        return betweenSeconds;
    }

    public boolean persistent() {
        return persistent;
    }
}
