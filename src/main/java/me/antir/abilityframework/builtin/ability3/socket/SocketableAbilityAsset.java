package me.antir.abilityframework.builtin.ability3.socket;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;

/**
 * An ability that accepts runtime modifier sockets: {@code "Type": "SocketableAbility"}
 * plus a {@code "Sockets"} capacity. A plain {@code AbilityAsset} subtype registered into
 * the SAME ability map (the Interaction-style seam — see
 * {@code AbilityRegistries.registerAbilityType}), so socketing stays opt-in specialization
 * and the base asset schema knows nothing about it. Everything else (params, moves,
 * leveling, compile) is inherited unchanged.
 */
public class SocketableAbilityAsset extends AbilityAsset
{
    public static final BuilderCodec<SocketableAbilityAsset> CODEC = BuilderCodec.builder(
            SocketableAbilityAsset.class, SocketableAbilityAsset::new, AbilityAsset.CODEC)
        .append(new KeyedCodec<>("Sockets", Codec.INTEGER), (a, v) -> a.sockets = v, a -> a.sockets)
        .documentation("How many owned modifiers can be slotted into this ability at runtime (/aaf mod).").add()
        .build();

    private int sockets;

    public SocketableAbilityAsset() {}

    /** Socket capacity; never negative. */
    public int sockets() {
        return Math.max(0, sockets);
    }

    @Override
    protected BuilderCodec<? extends AbilityAsset> selfCodec() {
        return CODEC;
    }

    @Override
    protected void inheritFrom(AbilityAsset parent)
    {
        super.inheritFrom(parent);
        if (parent instanceof SocketableAbilityAsset socketable) sockets = socketable.sockets;
    }
}
