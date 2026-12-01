package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Ability-level config for the native charge bank — the persisted "combo" charge. One move banks it
 * (a Chargeable with {@code BankCharge}) and another spends it (a Chargeable with {@code UseChargeBank}
 * plus a {@code SpendChargeBank} action in the success branch). A player can only charge one ability at
 * a time, so the store itself is a SINGLE value on AbilityCooldowns (not per ability); this def just tunes
 * the cap and idle decay applied while the ability that owns it is the one charging.
 */
public class ChargeBankDef
{
    public static final BuilderCodec<ChargeBankDef> CODEC = BuilderCodec.builder(ChargeBankDef.class, ChargeBankDef::new)
        .<Float>append(new KeyedCodec<>("Max", Codec.FLOAT), (d, v) -> d.max = v, d -> d.max)
        .documentation("Cap on banked charge in fraction units (1.0 = one full charge; >1 allows overcharge).").add()
        .<Float>append(new KeyedCodec<>("DecayPerSecond", Codec.FLOAT), (d, v) -> d.decayPerSecond = v, d -> d.decayPerSecond)
        .documentation("Fraction of charge that leaks per second while idle (0 = banked charge is permanent).").add()
        .<Float>append(new KeyedCodec<>("HoldSeconds", Codec.FLOAT), (d, v) -> d.holdSeconds = v, d -> d.holdSeconds)
        .documentation("Grace before decay starts, so a freshly banked charge HOLDS at its value (default 0). "
                + "Without one the top tier is a zero-width band — a full bank equals the last threshold exactly, "
                + "and decay starts the same tick it is written, so 'fully charged' can never be observed by a "
                + "player reacting to it. Set this to however long a full charge should stay actionable.").add()
        .build();

    private float max = 1.0f;
    private float decayPerSecond = 0.0f;
    private float holdSeconds = 0.0f;

    public float max() {
        return max;
    }

    public float decayPerSecond() {
        return decayPerSecond;
    }

    public float holdSeconds() {
        return holdSeconds;
    }

    public void link(LinkContext ctx)
    {
        if (max <= 0.0f) ctx.error("ChargeBank Max must be > 0");
        if (decayPerSecond < 0.0f) ctx.error("ChargeBank DecayPerSecond must be >= 0");
        if (holdSeconds < 0.0f) ctx.error("ChargeBank HoldSeconds must be >= 0");
    }
}
