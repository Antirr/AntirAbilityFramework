package me.antir.abilityframework.builtin.attributes.data.clamp;

import com.hypixel.hytale.codec.builder.BuilderCodec;

/** No-op bound — passes the value through unchanged. */
public class NoBound implements IAttributeBound
{
    public static final BuilderCodec<NoBound> CODEC = BuilderCodec.builder(NoBound.class, NoBound::new).build();
    public static final NoBound INSTANCE = new NoBound();

    @Override
    public double clamp(double value) { return value; }
}
